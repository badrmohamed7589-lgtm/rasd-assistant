package com.rasd.assistant.domain

/** مرجع فصل للمحلل بلا اعتماد على Room/UI. */
data class ClassRef(val id: Long, val name: String)

enum class AppDestination {
    HOME, STUDENTS, GRADES, DICTATION, TRASH, EDIT_LOG, SETTINGS, EXPORT, IMPORT, PHOTO, VOICE
}

enum class ExportKind { CSV, XLSX, PDF }

/**
 * أوامر التطبيق الشاملة (تنقّل/فصول/طلاب/إعدادات) منفصلة عن أوامر الدرجات.
 * المحلل لا ينفّذ؛ حذف الفصل يرجع نية فقط ويتطلب تأكيدًا مزدوجًا في VM.
 */
sealed class AppCommand {
    data class Open(val destination: AppDestination) : AppCommand()
    data class OpenClass(val classRef: ClassRef) : AppCommand()
    data class AddClass(val name: String) : AppCommand()
    data class DeleteClass(val classRef: ClassRef) : AppCommand()
    data class AddStudent(val name: String) : AppCommand()
    data class SearchStudent(val query: String) : AppCommand()
    object StartDictation : AppCommand()
    data class Export(val kind: ExportKind) : AppCommand()
    data class SetCurrentWeek(val week: Int) : AppCommand()
    data class AddWeek(val week: Int) : AppCommand()
    data class RemoveWeek(val week: Int) : AppCommand()
    /** null = مقسوم تلقائي بعدد الأسابيع. */
    data class SetDivisor(val divisor: Int?) : AppCommand()
    data class SetRounding(val rounding: AverageRounding) : AppCommand()
    data class AmbiguousClass(val candidates: List<ClassRef>) : AppCommand()
    data class ClassNotFound(val raw: String) : AppCommand()
    data class NeedName(val what: String) : AppCommand()
}

object AppCommandParser {
    private val ordinals = mapOf(
        "الاول" to 1, "اول" to 1, "الأول" to 1,
        "التاني" to 2, "الثاني" to 2, "تاني" to 2,
        "التالت" to 3, "الثالث" to 3, "تالت" to 3,
        "الرابع" to 4, "رابع" to 4, "الخامس" to 5, "خامس" to 5
    )
    private val openVerbs = setOf("افتح", "روح", "وديني", "اعرض", "طلع", "هات", "شوف", "جيب")
    private val addVerbs = setOf("ضيف", "اضف", "زود", "انشئ", "اعمل")
    private val deleteVerbs = setOf("احذف", "امسح", "شيل")

    fun parse(text: String, classes: List<ClassRef>): AppCommand? {
        val rawWords = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val tokens = ArabicText.tokens(text)
        if (tokens.isEmpty()) return null
        val joined = tokens.joinToString(" ")

        // إملاء
        if (tokens.any { it in setOf("املا", "الاملا", "املاء", "الاملاء") } &&
            tokens.any { it in setOf("ابدا", "شغل", "افتح", "روح") }
        ) return AppCommand.StartDictation

        // تصدير بصيغة محددة أو فتح شاشة التصدير
        if (tokens.any { it.startsWith("صدر") || it.startsWith("تصدير") || it == "نزل" }) {
            return when {
                tokens.any { it in setOf("اكسل", "xlsx", "excel") } ->
                    AppCommand.Export(ExportKind.XLSX)
                tokens.any { it in setOf("بي", "pdf", "دي", "اف") } && "pdf" in joined ->
                    AppCommand.Export(ExportKind.PDF)
                "csv" in tokens -> AppCommand.Export(ExportKind.CSV)
                else -> AppCommand.Open(AppDestination.EXPORT)
            }
        }

        // إعدادات الأسابيع/المقسوم/التقريب
        parseSettings(tokens)?.let { return it }

        // حذف فصل: قبل حظر المسح الجماعي في محلل الدرجات، لكنه لا يُنفذ هنا.
        if (tokens.any { it in deleteVerbs } && tokens.any { it in setOf("فصل", "الفصل") }) {
            return resolveClass(tokens, classes)
        }
        // إضافة فصل
        if (tokens.any { it in addVerbs } && tokens.any { it in setOf("فصل", "الفصل") }) {
            val name = nameAfter(rawWords, tokens, setOf("فصل", "الفصل"))
            return if (name.isBlank()) AppCommand.NeedName("اسم الفصل الجديد")
            else AppCommand.AddClass(name)
        }
        // فتح فصل
        if (tokens.any { it in openVerbs } && tokens.any { it in setOf("فصل", "الفصل") }) {
            return when (val r = resolveClass(tokens, classes)) {
                is AppCommand.DeleteClass -> AppCommand.OpenClass(r.classRef)
                else -> r
            }
        }
        // إضافة طالب (ليس تسجيل درجة: لا أسبوع/درجة)
        if (tokens.any { it in addVerbs } && tokens.any { it in setOf("طالب", "الطالب", "طالبه", "الطالبه") }) {
            val name = nameAfter(rawWords, tokens, setOf("طالب", "الطالب", "طالبه", "الطالبه"))
            return if (name.isBlank()) AppCommand.NeedName("اسم الطالب الجديد")
            else AppCommand.AddStudent(name)
        }
        // بحث طالب
        if (tokens.any { it in setOf("دور", "ابحث", "بحث", "فتش") }) {
            val q = nameAfter(rawWords, tokens, setOf("عن", "علي", "على", "طالب", "الطالب"))
                .ifBlank { rawWords.drop(1).joinToString(" ") }
            if (q.isNotBlank()) return AppCommand.SearchStudent(q)
        }

        // تنقّل لشاشات
        val dest = when {
            tokens.any { it in setOf("الرئيسيه", "الرئيسية", "البيت") } -> AppDestination.HOME
            tokens.any { it in setOf("السله", "سله") } -> AppDestination.TRASH
            "سجل" in tokens && tokens.any { it.startsWith("تعديل") } -> AppDestination.EDIT_LOG
            tokens.any { it in setOf("الاعدادات", "اعدادات") } -> AppDestination.SETTINGS
            tokens.any { it in setOf("الجدول", "جدول") } -> AppDestination.GRADES
            tokens.any { it in setOf("الطلاب", "الكشف", "قائمه") } &&
                tokens.any { it in openVerbs } -> AppDestination.STUDENTS
            tokens.any { it in setOf("استيراد", "المستورد") } -> AppDestination.IMPORT
            tokens.any { it in setOf("الصوره", "صوره", "الصور") } &&
                tokens.any { it in openVerbs } -> AppDestination.PHOTO
            tokens.any { it in setOf("الصوت", "الميكروفون", "المايك") } &&
                tokens.any { it in openVerbs } -> AppDestination.VOICE
            else -> null
        }
        if (dest != null && tokens.any { it in openVerbs || it in setOf("روح", "وديني") }) {
            return AppCommand.Open(dest)
        }
        return null
    }

    private fun parseSettings(tokens: List<String>): AppCommand? {
        fun numberAfter(vararg keys: String): Int? {
            val idx = tokens.indexOfFirst { it in keys }
            if (idx < 0) return null
            for (i in idx + 1 until tokens.size) {
                ArabicNumbers.parsePhrase(tokens, i)?.let {
                    if (it.value % 1.0 == 0.0) return it.value.toInt()
                }
                ordinals[tokens[i]]?.let { return it }
            }
            return null
        }
        // الأسبوع الحالي
        if ("الحالي" in tokens && tokens.any { it.startsWith("اسبوع") || it == "الاسبوع" }) {
            numberAfter("الحالي", "اسبوع", "الاسبوع")?.let {
                return AppCommand.SetCurrentWeek(it)
            }
        }
        // إضافة/حذف أسبوع من القائمة
        if (tokens.any { it in addVerbs } && tokens.any { it.startsWith("اسبوع") || it == "الاسبوع" }) {
            numberAfter("اسبوع", "الاسبوع")?.let { return AppCommand.AddWeek(it) }
        }
        if (tokens.any { it in deleteVerbs } &&
            tokens.any { it.startsWith("اسبوع") || it == "الاسبوع" } &&
            tokens.none { it in setOf("درجه", "الدرجه") }
        ) {
            numberAfter("اسبوع", "الاسبوع")?.let { return AppCommand.RemoveWeek(it) }
        }
        // مقسوم عليه
        if (tokens.any { it.contains("مقسوم") || it == "اقسم" || it == "قسمه" }) {
            if (tokens.any { it in setOf("تلقائي", "تلقائيا", "التلقائي") }) {
                return AppCommand.SetDivisor(null)
            }
            numberAfter("عليه", "علي", "مقسوم", "المقسوم")?.let {
                if (it > 0) return AppCommand.SetDivisor(it)
            }
        }
        // تقريب
        if (tokens.any { it.startsWith("تقريب") || it == "قرب" }) {
            return when {
                tokens.any { it in setOf("نص", "النص") } ->
                    AppCommand.SetRounding(AverageRounding.HALF)
                tokens.any { it in setOf("صحيح", "الصحيح") } ->
                    AppCommand.SetRounding(AverageRounding.INTEGER)
                tokens.any { it in setOf("دقيق", "الدقيق") } ->
                    AppCommand.SetRounding(AverageRounding.EXACT)
                else -> null
            }
        }
        return null
    }

    private fun resolveClass(tokens: List<String>, classes: List<ClassRef>): AppCommand {
        // اسم فصل صريح يطابق كلماته
        val byName = classes.filter { ref ->
            val nameTokens = ArabicText.tokens(ref.name)
            nameTokens.isNotEmpty() && nameTokens.all { it in tokens }
        }
        if (byName.size == 1) return AppCommand.DeleteClass(byName[0])
        if (byName.size > 1) return AppCommand.AmbiguousClass(byName)
        // ترتيب: فصل أول/ثاني أو فصل 1
        val idx = tokens.indexOfFirst { it in setOf("فصل", "الفصل") }
        val after = if (idx >= 0) tokens.drop(idx + 1) else tokens
        val ordinal = after.firstNotNullOfOrNull { ordinals[it] }
            ?: after.firstNotNullOfOrNull { ArabicNumbers.parsePhrase(listOf(it))?.value?.toInt() }
        if (ordinal != null) {
            val ref = classes.getOrNull(ordinal - 1)
            return if (ref != null) AppCommand.DeleteClass(ref)
            else AppCommand.ClassNotFound("فصل $ordinal")
        }
        return if (classes.size == 1) AppCommand.DeleteClass(classes[0])
        else AppCommand.AmbiguousClass(classes)
    }

    /** الاسم الخام بعد كلمة مفتاحية، محافظًا على إملاء المستخدم. */
    private fun nameAfter(
        rawWords: List<String>, tokens: List<String>, keys: Set<String>
    ): String {
        val idx = tokens.indexOfFirst { it in keys }
        if (idx < 0 || idx + 1 >= rawWords.size) return ""
        return rawWords.drop(idx + 1).joinToString(" ")
            .trim().trim('«', '»', '"', '،', ',')
    }
}
