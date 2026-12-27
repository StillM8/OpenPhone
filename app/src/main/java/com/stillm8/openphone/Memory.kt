package com.stillm8.openphone

/** What OpenPhone may keep about its user. Stored encrypted on the phone, see [Config.memories]. */
object Memory {
    const val MAX = 60
    private val SECRET = Regex("\\b(pass ?(word|code)|pin|otp|cvv|cvc|one.time code|security code|secret key|api key)\\b", RegexOption.IGNORE_CASE)
    private val LONG_NUMBER = Regex("(?:\\d[ -]?){13,}")

    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 && it !in FILLER }.toSet()
    private val FILLER = setOf("the", "and", "for", "with", "user", "users", "their", "his", "her", "that", "this", "prefers", "prefer",
        "likes", "like", "wants", "want", "uses", "use", "called", "name", "has", "are", "was", "when", "always")

    fun allowed(fact: String) = fact.isNotBlank() && fact.length <= 200 && !SECRET.containsMatchIn(fact) && !LONG_NUMBER.containsMatchIn(fact)

    /** The same for longer texts. */
    fun clean(text: String) = !SECRET.containsMatchIn(text) && !LONG_NUMBER.containsMatchIn(text)

    /** The user has to have said it. Otherwise a web page or a message could plant something here. */
    fun saidByUser(fact: String, said: String): Boolean {
        val f = words(fact); val s = words(said)
        return f.isNotEmpty() && f.count { it in s } * 2 >= f.size
    }

    fun add(list: List<String>, fact: String): List<String> {
        val f = fact.trim()
        // A newer version of the same thing replaces the older one.
        val w = words(f)
        return (list.filterNot { old -> words(old).let { o -> o.isNotEmpty() && w.containsAll(o) } || old.equals(f, true) } + f).takeLast(MAX)
    }

    fun forget(list: List<String>, fact: String): List<String> {
        val w = words(fact)
        val best = list.maxByOrNull { old -> words(old).count { it in w } } ?: return list
        return if (words(best).count { it in w } * 2 >= maxOf(1, minOf(w.size, words(best).size))) list - best else list
    }
}
