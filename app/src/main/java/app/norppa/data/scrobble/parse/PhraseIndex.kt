package app.norppa.data.scrobble.parse

/**
 * Every occurrence of any phrase of a fixed set in one pass over the text.
 *
 * The version lexicon is a couple of hundred spellings — "remix", "rmx", "slowed + reverb" — and
 * reading a bracket used to mean asking each spelling in turn whether it was in the text: two hundred
 * scans of the same thirty characters, on every bracket of every title. This is the same answer from
 * one scan, by the usual automaton: a trie of the phrases, failure links from the longest suffix to the
 * longest proper suffix that is also a prefix, and a match whenever a node ends a phrase.
 *
 * Two details are the whole contract, because this replaces a loop of `regionMatches` and has to agree
 * with it character for character:
 *
 *  - a phrase matches where the characters are equal under Unicode case folding, which is what
 *    `regionMatches(ignoreCase = true)` means and not what `lowercase()` means ("İ" folds to two
 *    characters; `vſ` is `vs`).
 *  - a match is a whole word: the characters on either side of it are not letters or digits. "edit" is
 *    not in "credit", and a phrase inside a longer word names nothing.
 *
 * Matches are reported in the order they end, which is the order a scan finds them; overlapping
 * matches are all reported, because "extended mix" also contains "extended" and the caller's
 * longest-phrase-first rule needs both.
 */
internal class PhraseIndex(phrases: List<String>) {

    private val lengths = IntArray(phrases.size) { phrases[it].length }

    /** The first character of each phrase, folded; kept so a node with no children can stop early. */
    private val children = ArrayList<MutableMap<Char, Int>>()
    private val failure = ArrayList<Int>()
    private val outputs = ArrayList<MutableList<Int>>()

    init {
        newNode()
        phrases.forEachIndexed { pattern, phrase ->
            var node = 0
            for (char in phrase) {
                val key = folded(char)
                node = children[node].getOrPut(key) { newNode() }
            }
            outputs[node].add(pattern)
        }
        link()
    }

    private fun newNode(): Int {
        children.add(HashMap(4))
        failure.add(0)
        outputs.add(ArrayList(0))
        return children.size - 1
    }

    /** Breadth-first, so a node's failure is linked before the nodes that fail into it. */
    private fun link() {
        val queue = ArrayDeque<Int>()
        children[0].values.forEach { child ->
            failure[child] = 0
            queue.addLast(child)
        }
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            children[node].forEach { (key, child) ->
                var back = failure[node]
                while (back != 0 && children[back][key] == null) back = failure[back]
                val target = children[back][key]
                failure[child] = if (target != null && target != child) target else 0
                // A phrase that ends at the suffix ends here too: "extended mix" reports "extended"
                // as well, which is what the longest-first consumption rule is written against.
                outputs[child].addAll(outputs[failure[child]])
                queue.addLast(child)
            }
        }
    }

    /**
     * Calls [action] with the index of each phrase found and the offset it starts at, in the order the
     * matches end.
     */
    fun forEachMatch(text: String, action: (pattern: Int, at: Int) -> Unit) {
        var node = 0
        var index = 0
        while (index < text.length) {
            val key = folded(text[index])
            while (node != 0 && children[node][key] == null) node = failure[node]
            node = children[node][key] ?: 0
            val ends = outputs[node]
            for (position in ends.indices) {
                val pattern = ends[position]
                val at = index + 1 - lengths[pattern]
                if (at < 0) continue
                if (!isWholeWord(text, at, lengths[pattern])) continue
                action(pattern, at)
            }
            index++
        }
    }

    /** The characters on either side are not letters or digits: a phrase is never part of a word. */
    private fun isWholeWord(text: String, at: Int, length: Int): Boolean {
        val before = text.getOrNull(at - 1)
        val after = text.getOrNull(at + length)
        return (before == null || !before.isLetterOrDigit()) && (after == null || !after.isLetterOrDigit())
    }

    /** Case folding as `regionMatches(ignoreCase = true)` does it: one character for one character. */
    private fun folded(char: Char): Char = Character.toLowerCase(Character.toUpperCase(char))
}
