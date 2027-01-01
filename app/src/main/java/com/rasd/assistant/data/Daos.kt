package com.rasd.assistant.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * واجهات الوصول للبيانات. صفوف الدرجات تحمل الخانات الثلاث
 * (تقييم/واجب/مواظبة) ومجموعها وعلامة المجموع القديم، وSELECT * تجلبها
 * كلها بلا استعلامات خاصة. المتوسطات لا تُحسب بـSQL هنا: تُجلب حالات الدرجات
 * وتُحوَّل إلى GradeState ثم يحسبها AverageCalculator في domain، حتى يبقى
 * تعريف المتوسط (÷عدد الأسابيع المسموحة حاليًا والمرصود فقط) في مكان واحد مختبَر.
 */

@Dao
interface ClassDao {

    @Query("SELECT * FROM classes ORDER BY id ASC")
    fun observeAll(): Flow<List<ClassEntity>>

    @Query("SELECT * FROM classes ORDER BY id ASC")
    suspend fun getAll(): List<ClassEntity>

    @Query("SELECT * FROM classes WHERE id = :classId")
    fun observeById(classId: Long): Flow<ClassEntity?>

    @Query("SELECT * FROM classes WHERE id = :classId")
    suspend fun getById(classId: Long): ClassEntity?

    @Query("SELECT COUNT(*) FROM classes")
    suspend fun count(): Int

    @Insert
    suspend fun insert(clazz: ClassEntity): Long

    @Update
    suspend fun update(clazz: ClassEntity)

    @Delete
    suspend fun delete(clazz: ClassEntity)
}

@Dao
interface StudentDao {

    /** طلاب فصل بترتيب الكشف (رقم الجلوس) ثم الاسم عند التعادل. */
    @Query(
        "SELECT * FROM students WHERE classId = :classId " +
            "ORDER BY seatNumber ASC, name ASC"
    )
    fun observeByClass(classId: Long): Flow<List<StudentEntity>>

    @Query(
        "SELECT * FROM students WHERE classId = :classId " +
            "ORDER BY seatNumber ASC, name ASC"
    )
    suspend fun getByClass(classId: Long): List<StudentEntity>

    @Query("SELECT * FROM students WHERE id = :studentId")
    suspend fun getById(studentId: Long): StudentEntity?

    /**
     * بحث بالاسم المطبّع (المستدعي يطبّع الاستعلام بـArabicText.normalize
     * ويهرّب % و_ و\). المطابقة جزئية، والترتيب بترتيب الكشف.
     */
    @Query(
        "SELECT * FROM students WHERE classId = :classId " +
            "AND normalizedName LIKE '%' || :normalizedQuery || '%' ESCAPE '\\' " +
            "ORDER BY seatNumber ASC, name ASC"
    )
    suspend fun searchNormalized(classId: Long, normalizedQuery: String): List<StudentEntity>

    @Query(
        "SELECT * FROM students WHERE classId = :classId AND normalizedName = :normalizedName " +
            "ORDER BY seatNumber ASC"
    )
    suspend fun findByNormalizedName(classId: Long, normalizedName: String): List<StudentEntity>

    @Query("SELECT MAX(seatNumber) FROM students WHERE classId = :classId")
    suspend fun maxSeatNumber(classId: Long): Int?

    @Query("SELECT COUNT(*) FROM students WHERE classId = :classId")
    suspend fun countByClass(classId: Long): Int

    @Insert
    suspend fun insert(student: StudentEntity): Long

    @Insert
    suspend fun insertAll(students: List<StudentEntity>): List<Long>

    @Update
    suspend fun update(student: StudentEntity)

    @Query("UPDATE students SET active = :active WHERE id = :studentId")
    suspend fun setActive(studentId: Long, active: Boolean)
}

/** صف سلة: الدرجة الممسوحة مع اسم الطالب والفصل للعرض. */
data class TrashGradeRow(
    @Embedded val grade: GradeEntity,
    val studentName: String,
    val seatNumber: Int,
    @ColumnInfo(name = "className") val className: String,
    @ColumnInfo(name = "classId") val classId: Long
)

@Dao
interface GradeDao {

    /** كل درجات فصل بما فيها الممسوحة (لتمييز «ممسوح» بصريًا عن «غير مرصود»). */
    @Query(
        "SELECT g.* FROM grades g JOIN students s ON s.id = g.studentId " +
            "WHERE s.classId = :classId ORDER BY s.seatNumber ASC, g.week ASC"
    )
    fun observeAllForClass(classId: Long): Flow<List<GradeEntity>>

    /** درجات فصل النشطة فقط (بلا ممسوح) — أساس حساب المتوسطات. */
    @Query(
        "SELECT g.* FROM grades g JOIN students s ON s.id = g.studentId " +
            "WHERE s.classId = :classId AND g.deletedAt IS NULL " +
            "ORDER BY s.seatNumber ASC, g.week ASC"
    )
    fun observeActiveForClass(classId: Long): Flow<List<GradeEntity>>

    @Query(
        "SELECT * FROM grades WHERE studentId = :studentId AND deletedAt IS NULL " +
            "ORDER BY week ASC"
    )
    suspend fun getActiveForStudent(studentId: Long): List<GradeEntity>

    @Query("SELECT * FROM grades WHERE studentId = :studentId ORDER BY week ASC")
    suspend fun getAllForStudent(studentId: Long): List<GradeEntity>

    /** صف طالب/أسبوع بما فيه الممسوح — الفهرس الفريد يضمن صفًا واحدًا على الأكثر. */
    @Query("SELECT * FROM grades WHERE studentId = :studentId AND week = :week")
    suspend fun get(studentId: Long, week: Int): GradeEntity?

    @Query("SELECT * FROM grades WHERE id = :gradeId")
    suspend fun getById(gradeId: Long): GradeEntity?

    /**
     * عدد الدرجات غير الممسوحة (مرصودة أو غياب) في أسبوع بعينه عبر كل
     * الفصول، لتنبيه الواجهة قبل حذف الأسبوع من قائمة الأسابيع المسموحة.
     * الحذف من القائمة لا يمسّ هذه الصفوف؛ العدد للتنبيه فقط.
     */
    @Query(
        "SELECT COUNT(*) FROM grades WHERE week = :week AND deletedAt IS NULL"
    )
    suspend fun countActiveInWeek(week: Int): Int

    /**
     * إدراج أو تحديث حسب المفتاح الأساسي. إعادة الرصد على صف ممسوح تمرّ من هنا
     * بنفس id الصف القديم فيُستعاد ويُحدَّث بدل إنشاء صف مكرر.
     * يتطلب Room 2.5+ (@Upsert).
     */
    @Upsert
    suspend fun upsert(grade: GradeEntity): Long

    @Update
    suspend fun update(grade: GradeEntity)

    // ---- السلة ----

    /** الممسوح ما زال داخل مدة الاحتفاظ (deletedAt >= cutoff). */
    @Query(
        "SELECT g.*, s.name AS studentName, s.seatNumber AS seatNumber, " +
            "c.name AS className, s.classId AS classId " +
            "FROM grades g JOIN students s ON s.id = g.studentId " +
            "JOIN classes c ON c.id = s.classId " +
            "WHERE g.deletedAt IS NOT NULL AND g.deletedAt >= :cutoff " +
            "ORDER BY g.deletedAt DESC"
    )
    fun observeTrash(cutoff: Long): Flow<List<TrashGradeRow>>

    @Query(
        "SELECT COUNT(*) FROM grades WHERE deletedAt IS NOT NULL AND deletedAt >= :cutoff"
    )
    suspend fun countTrash(cutoff: Long): Int

    /**
     * الحذف الفيزيائي الوحيد في التطبيق: ممسوح أقدم من مدة الاحتفاظ فقط.
     * يرجع عدد الصفوف المحذوفة.
     */
    @Query("DELETE FROM grades WHERE deletedAt IS NOT NULL AND deletedAt < :cutoff")
    suspend fun purgeDeletedBefore(cutoff: Long): Int
}

@Dao
interface EditLogDao {

    @Insert
    suspend fun insert(log: EditLogEntity): Long

    @Query("SELECT * FROM edit_log WHERE id = :logId")
    suspend fun getById(logId: Long): EditLogEntity?

    /** أحدث عمليات فصل للعرض في شاشة السجل. */
    @Query(
        "SELECT * FROM edit_log WHERE classId = :classId " +
            "ORDER BY timestamp DESC, id DESC LIMIT :limit"
    )
    fun observeRecent(classId: Long, limit: Int = 100): Flow<List<EditLogEntity>>

    /**
     * مكدّس التراجع: آخر عمليات غير متراجع عنها داخل النافذة الزمنية،
     * الأحدث أولًا. عمليات UNDO نفسها لا تُتراجع عنها (لا redo).
     * لأن هذا استعلام على القاعدة، التراجع يعمل بعد قتل العملية وإعادة فتحها
     * ما دامت النافذة (30 ثانية افتراضيًا) لم تنقضِ.
     */
    @Query(
        "SELECT * FROM edit_log WHERE undoneAt IS NULL AND opType != 'UNDO' " +
            "AND timestamp >= :since ORDER BY timestamp DESC, id DESC LIMIT :limit"
    )
    suspend fun undoableStack(since: Long, limit: Int = 20): List<EditLogEntity>

    @Query(
        "SELECT * FROM edit_log WHERE undoneAt IS NULL AND opType != 'UNDO' " +
            "AND timestamp >= :since ORDER BY timestamp DESC, id DESC LIMIT 1"
    )
    suspend fun latestUndoable(since: Long): EditLogEntity?

    @Query("UPDATE edit_log SET undoneAt = :undoneAt WHERE id = :logId")
    suspend fun markUndone(logId: Long, undoneAt: Long)
}

@Dao
interface AverageOverrideDao {

    @Query("SELECT * FROM average_overrides WHERE studentId = :studentId")
    suspend fun get(studentId: Long): AverageOverrideEntity?

    /** overrides طلاب فصل واحد، لعرض المتوسطات المعدّلة حيّة. */
    @Query(
        "SELECT o.* FROM average_overrides o JOIN students s ON s.id = o.studentId " +
            "WHERE s.classId = :classId"
    )
    fun observeByClass(classId: Long): Flow<List<AverageOverrideEntity>>

    @Query("SELECT * FROM average_overrides")
    suspend fun getAll(): List<AverageOverrideEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(override: AverageOverrideEntity)

    @Query("DELETE FROM average_overrides WHERE studentId = :studentId")
    suspend fun delete(studentId: Long)
}

@Dao
interface SettingsDao {

    @Query("SELECT * FROM settings WHERE id = 1")
    fun observe(): Flow<SettingsEntity?>

    @Query("SELECT * FROM settings WHERE id = 1")
    suspend fun get(): SettingsEntity?

    /** صف واحد بمفتاح ثابت، فالاستبدال آمن ولا أبناء له. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(settings: SettingsEntity)

    @Query("UPDATE settings SET activeClassId = :classId WHERE id = 1")
    suspend fun setActiveClass(classId: Long?)
}
