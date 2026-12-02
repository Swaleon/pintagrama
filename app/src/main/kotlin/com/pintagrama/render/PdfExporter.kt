package com.pintagrama.render

import android.graphics.Color
import android.graphics.pdf.PdfDocument
import com.pintagrama.core.io.Exporter
import com.pintagrama.core.model.Score
import com.pintagrama.core.render.Align
import com.pintagrama.core.render.PagePlanner
import com.pintagrama.core.render.ScoreLayouter
import com.pintagrama.core.render.TextCmd
import java.io.ByteArrayOutputStream

/** Writes a vector PDF (A4) with the title block on the first page. */
object PdfExporter : Exporter {
    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val MARGIN = 46f

    override val id = "pdf"
    override val extension = "pdf"
    override val mimeType = "application/pdf"

    override fun export(score: Score): ByteArray {
        val width = PAGE_W.toFloat()
        // Smaller staff space for big scores so a line still holds a few measures.
        val sp = if (score.parts.size > 3) 4.6f else if (score.parts.size > 1) 5.4f else 6.4f
        val layout = ScoreLayouter.layout(score, width, sp, MARGIN)
        val headerH = if (score.composer.isBlank()) 54f else 66f
        val plan = PagePlanner.plan(layout.systems.map { it.height }, PAGE_H.toFloat(), MARGIN, headerH)
        val painter = CommandPainter(Color.BLACK, Color.WHITE, voiceColors = null, showGhosts = false)

        val doc = PdfDocument()
        try {
            plan.pages.forEachIndexed { pi, placements ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pi + 1).create())
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)
                if (pi == 0) {
                    val title = mutableListOf<com.pintagrama.core.render.Cmd>(
                        TextCmd(width / 2f, MARGIN + 22f, 24f, score.title.ifBlank { "Sin título" }, bold = true),
                    )
                    if (score.composer.isNotBlank()) {
                        title += TextCmd(width - MARGIN, MARGIN + 44f, 11f, score.composer, italic = true, align = Align.RIGHT)
                    }
                    painter.draw(canvas, title)
                }
                placements.forEach { p ->
                    canvas.save()
                    canvas.translate(0f, p.y)
                    painter.draw(canvas, layout.systems[p.system].commands)
                    canvas.restore()
                }
                if (plan.pages.size > 1) {
                    painter.draw(
                        canvas,
                        listOf(TextCmd(width / 2f, PAGE_H - 22f, 9f, "${pi + 1} / ${plan.pages.size}")),
                    )
                }
                doc.finishPage(page)
            }
            val out = ByteArrayOutputStream()
            doc.writeTo(out)
            return out.toByteArray()
        } finally {
            doc.close()
        }
    }
}
