package app.lumbre

import java.util.TreeSet

/** A conversation in a tribe: all of them, or some. */
class Place(val camp: Camp, val circle: Long, val people: Set<Int>) { // without us. Nobody: all
    constructor(camp: Camp, t: Task) : this(camp, t.circle(), if (t.family) emptySet() else t.list.filterTo(TreeSet()) { it != camp.hearth.me })

    fun same(o: Place) = camp === o.camp && circle == o.circle

    fun tasks() = camp.hearth.tasks

    fun all() = tasks().of(circle)

    fun name(person: Int, a: MainActivity): String = if (person == camp.hearth.me) a.getString(R.string.me) else camp.called(person)

    fun names(all: Iterable<Int>, a: MainActivity) = all.joinToString(", ") { name(it, a) }

    /** Which tribe, if there are several, and who sees it. */
    fun label(a: MainActivity) = camp.title(if (people.isEmpty()) a.getString(R.string.everybody) else "\ud83d\udd12 " + a.getString(R.string.only_you_and, names(people, a)))
}
