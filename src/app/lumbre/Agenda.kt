package app.lumbre

/**
 * Everything one has, of all tribes and people together. What was written in several places is shown once.
 * Only here, on this screen: no tribe gets to know that there is another one.
 */
object Agenda {
    /** One line: the same thing, in every place where it stands. */
    class Row(t: Task, tribe: Int) {
        @JvmField val all: MutableList<Task> = arrayListOf(t)
        @JvmField val tribes: MutableList<Int> = arrayListOf(tribe) // of each of them

        internal fun add(t: Task, tribe: Int) {
            all.add(t)
            tribes.add(tribe)
        }

        fun first() = all[0]

        fun done() = all.all { it.done() }

        /** The same words at the same time. Without a day we cannot know: to call somebody may be another thing here and there. Twice in one place is meant so. */
        internal fun same(t: Task, tribe: Int): Boolean {
            val f = first()
            if (t.day() == 0 || t.day() != f.day() || t.hour() != f.hour() || t.event() != f.event() || key(t) != key(f)) return false
            return all.indices.none { tribes[it] == tribe && all[it].circle() == t.circle() }
        }
    }

    private fun key(t: Task) = t.text().trim { it <= ' ' }.replace(Regex(" +"), " ").lowercase()

    /** What there is in each tribe, in one list: first what has a day, in order. Without what is to be bought, and without what only costs. */
    @JvmStatic
    fun of(tribes: List<List<Task>>): MutableList<Row> {
        val known = HashMap<String, MutableList<Row>>()
        val out = ArrayList<Row>()
        for ((i, tribe) in tribes.withIndex()) for (t in tribe) {
            if (t.text().isEmpty() || t.shop()) continue
            val like = known.getOrPut(t.day().toString() + key(t)) { ArrayList() }
            val row = like.firstOrNull { it.same(t, i) }
            if (row != null) row.add(t, i)
            else {
                val new = Row(t, i)
                like.add(new)
                out.add(new)
            }
        }
        out.sortWith { a, b -> Tasks.sooner(a.first(), b.first()) }
        return out
    }
}
