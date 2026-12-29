package com.davnozdu.openvision.text

/** A piece of a page as the browser describes it to those who cannot see it. [role]: «heading», «navigation»; empty: it does not say. */
class PageNode(val role: String, val text: String, val children: List<PageNode> = emptyList())

/** The article of a page without what stands around it: the menu, the heading of the site, what else there is to read. */
object PageText {
    private val around = setOf("navigation", "banner", "contentInfo", "complementary", "search", "menu", "menuBar", "toolbar", "tabList", "button", "popUpButton",
        "textField", "searchBox", "checkBox", "comboBoxSelect", "comboBoxMenuButton", "alertDialog", "dialog", "progressIndicator", "docPageBreak")
    /** These stand within a line, everything else begins a new one. */
    private val inline = setOf("staticText", "inlineTextBox", "link", "emphasis", "strong", "mark", "code", "time", "superscript", "subscript", "abbr", "lineBreak", "docNoteRef")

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
        fun end() { line.toString().replace(gap, " ").replace(loose, "$1").trim().let { if (it.isNotEmpty()) out += it }; line.clear() }
        fun visit(node: PageNode) {
            if (node.role in around) return
            val within = node.role in inline
            if (!within) end()
            if (node.text.isNotBlank()) line.append(' ').append(node.text)
            // What has a text of its own says in it what is inside.
            else node.children.forEach(::visit)
            if (!within) end()
        }
        visit(root)
        end()
        // The same line again, one after another or far apart, is a caption or a button.
        val seen = HashSet<String>()
        return out.filter { it.length > 200 || seen.add(it) }
    }

    private val gap = Regex("[\\s\u00a0]+")
    private val loose = Regex(" ([.,;:!?»)])")
    /** Shorter than that it is a notice and not an article. */
    const val ENOUGH = 500
}
