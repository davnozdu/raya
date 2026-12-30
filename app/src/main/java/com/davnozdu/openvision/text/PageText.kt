package com.davnozdu.openvision.text

/** A piece of a page as the browser describes it to those who cannot see it. [role]: «heading», «navigation»; empty: it does not say. */
class PageNode(val role: String, val text: String, val children: List<PageNode> = emptyList())

/** The article of a page without what stands around it: the menu, the heading of the site, what else there is to read. */
object PageText {
    private val around = setOf("navigation", "banner", "contentInfo", "complementary", "search", "menu", "menuBar", "toolbar", "tabList", "button", "popUpButton",
        "textField", "searchBox", "checkBox", "comboBoxSelect", "comboBoxMenuButton", "alertDialog", "dialog", "progressIndicator", "docPageBreak")
    /** These stand within a line, everything else begins a new one. */
    private val inline = setOf("staticText", "inlineTextBox", "link", "emphasis", "strong", "mark", "code", "time", "superscript", "subscript", "abbr", "lineBreak", "listMarker", "docNoteRef")
    /** A piece without a meaning of its own: a part of the line that it stands in, or a box with lines of its own. */
    private const val PLAIN = "genericContainer"

    fun of(page: PageNode): String {
        val all = lines(page)
        val whole = all.sumOf { it.length }
        // Every comment may be an «article» too, so it is the longest that counts.
        val best = found(page, "article").map(::lines).maxByOrNull { l -> l.sumOf { it.length } }?.takeIf { l -> l.sumOf { it.length }.let { it >= ENOUGH && it * 3 >= whole } }
            ?: found(page, "main").map(::lines).maxByOrNull { l -> l.sumOf { it.length } }?.takeIf { l -> l.sumOf { it.length } >= ENOUGH }
        return (best ?: all).joinToString("\n")
    }

    private fun found(node: PageNode, role: String): List<PageNode> = if (node.role == role) listOf(node) else if (node.role in around) emptyList() else node.children.flatMap { found(it, role) }

    private fun lines(root: PageNode): List<String> {
        val out = ArrayList<String>()
        val line = StringBuilder()
        var title = -1
        fun end() { line.toString().replace(gap, " ").replace(loose, "$1").replace(open, "$1").trim().let { if (it.isNotEmpty()) out += it }; line.clear() }
        fun visit(node: PageNode, part: Boolean) {
            // What a picture shows is told to those who cannot see it, and is not in the text.
            if (node.role in around || node.role == "image") return
            val within = part || node.role in inline
            if (!within) end()
            if (node.text.isNotBlank()) line.append(' ').append(node.text)
            // What has a text of its own says in it what is inside.
            else {
                val sentence = node.children.any { it.role in inline && it.role != "link" && (it.text.isNotBlank() || it.children.isNotEmpty()) }
                for (child in node.children) visit(child, part || sentence && child.role == PLAIN && small(child))
            }
            val heads = title < 0 && node.role == "heading" && line.isNotBlank()
            if (!within) end()
            if (heads) title = out.size - 1
        }
        visit(root, false)
        end()
        // The section, the date and the name of the author often stand above the title.
        if (title > 0 && out.subList(0, title).all { it.length < 120 }) out.add(0, out.removeAt(title))
        // The same line again, one after another or far apart, is a caption or a button.
        val seen = HashSet<String>()
        return out.filter { it.length > 200 || seen.add(it) }
    }

    /** There is nothing in it that begins a line. */
    private fun small(node: PageNode): Boolean = (node.role in inline || node.role == PLAIN) && node.children.all(::small)

    private val gap = Regex("[\\s\u00a0]+")
    private val loose = Regex(" ([.,;:!?»)])")
    private val open = Regex("([«(]) ")
    /** Shorter than that it is a notice and not an article. */
    const val ENOUGH = 500
}
