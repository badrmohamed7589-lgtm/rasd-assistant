package com.rasd.assistant.domain

/**
 * الأسابيع المسموح الرصد فيها افتراضيًا: 12 أسبوعًا.
 * القائمة قابلة للتعديل من إعدادات التطبيق (قرار بدر 2027-01-01):
 * إضافة/حذف أسابيع، والمتوسط يُحسب على عدد الأسابيع المسموحة الحالي.
 * حذف أسبوع من القائمة لا يحذف درجاته: تبقى محفوظة، تُستبعد من
 * المتوسط والتصدير ما دام الأسبوع غير مسموح، وتعود تلقائيًا لو أُعيد.
 */
object AllowedWeeks {
    val weeks: List<Int> = listOf(2, 3, 4, 5, 7, 8, 9, 10, 11, 13, 14, 15)

    /** عدد الأسابيع الافتراضية (مقام المتوسط عند عدم تخصيص القائمة). */
    const val COUNT: Int = 12

    fun isAllowed(week: Int): Boolean = week in weeks

    fun isAllowed(week: Int, allowed: List<Int>): Boolean = week in allowed

    /** ترتيب الأسبوع داخل القائمة الافتراضية (0-based) أو -1. */
    fun indexOf(week: Int): Int = weeks.indexOf(week)
}

/**
 * قائمة أسابيع مسموحة مُتحقق منها: غير فارغة، فريدة، مرتبة تصاعديًا،
 * وكل أسبوع بين 1 و52. تُحفظ في الإعدادات كنص مفصول بفواصل.
 */
data class WeeksConfig(val weeks: List<Int>) {
    init {
        require(weeks.isNotEmpty()) { "قائمة الأسابيع المسموحة لا يمكن أن تكون فارغة" }
        require(weeks.all { it in 1..52 }) { "الأسبوع يجب أن يكون بين 1 و52" }
        require(weeks.distinct().size == weeks.size) { "أسابيع مكررة في القائمة" }
        require(weeks == weeks.sorted()) { "الأسابيع يجب أن تكون مرتبة تصاعديًا" }
    }

    val count: Int get() = weeks.size

    fun isAllowed(week: Int): Boolean = week in weeks

    fun serialize(): String = weeks.joinToString(",")

    /** قائمة جديدة بإضافة أسبوع (مرتبة)، أو نفسها إن كان موجودًا. */
    fun withWeek(week: Int): WeeksConfig =
        if (week in weeks) this else WeeksConfig((weeks + week).sorted())

    /** قائمة جديدة بحذف أسبوع. حذف آخر أسبوع مرفوض (القائمة لا تفرغ). */
    fun withoutWeek(week: Int): WeeksConfig {
        require(weeks.size > 1 || week !in weeks) {
            "لا يمكن حذف آخر أسبوع مسموح؛ المتوسط يحتاج أسبوعًا واحدًا على الأقل"
        }
        return WeeksConfig(weeks - week)
    }

    companion object {
        val DEFAULT: WeeksConfig = WeeksConfig(AllowedWeeks.weeks)

        /** تحليل نص الإعدادات؛ أي نص تالف يرجع للافتراضي بدل الانهيار. */
        fun parse(text: String?): WeeksConfig {
            if (text.isNullOrBlank()) return DEFAULT
            val parsed = text.split(",").mapNotNull { it.trim().toIntOrNull() }
            return runCatching { WeeksConfig(parsed.distinct().sorted()) }
                .getOrDefault(DEFAULT)
        }
    }
}
