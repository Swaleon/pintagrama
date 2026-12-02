package com.pintagrama.core.render

/** Distributes systems over printed pages. */
object PagePlanner {
    /** Which systems go on which page, and the y offset of each one measured from the top of its page. */
    class Plan(val pages: List<List<Placement>>)

    data class Placement(val system: Int, val y: Float)

    /**
     * Fills pages top to bottom. [headerHeight] is the extra space the title block takes on the first page;
     * [margin] is kept free at the top and bottom of every page. A system taller than a page still gets
     * a page of its own instead of being dropped.
     */
    fun plan(heights: List<Float>, pageHeight: Float, margin: Float, headerHeight: Float): Plan {
        val pages = mutableListOf<MutableList<Placement>>(mutableListOf())
        var y = margin + headerHeight
        heights.forEachIndexed { i, h ->
            val page = pages.last()
            if (page.isNotEmpty() && y + h > pageHeight - margin) {
                pages += mutableListOf<Placement>()
                y = margin
            }
            pages.last() += Placement(i, y)
            y += h
        }
        return Plan(pages)
    }
}
