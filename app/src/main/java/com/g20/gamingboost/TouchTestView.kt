package com.g20.gamingboost

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View

/** Área de teste: desenha o caminho do dedo e mede falhas/atrasos no touch. */
class TouchTestView(c: Context) : View(c) {
    private val dens = c.resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF22C55E.toInt(); style = Paint.Style.STROKE
        strokeWidth = 5f * dens; strokeCap = Paint.Cap.ROUND
    }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt(); textSize = 13f * dens
    }
    private val path = Path()
    private var first = 0L
    private var last = 0L
    private var maxGap = 0L
    private var events = 0
    private var result = "Arraste o dedo\ndevagar e depois rápido.\nSolte para ver o resultado."

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthSpec), (360 * dens).toInt())
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                path.reset(); path.moveTo(e.x, e.y)
                first = e.eventTime; last = e.eventTime; maxGap = 0L; events = 0
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.historySize) path.lineTo(e.getHistoricalX(i), e.getHistoricalY(i))
                path.lineTo(e.x, e.y)
                val gap = e.eventTime - last
                if (gap > maxGap) maxGap = gap
                last = e.eventTime
                events += e.historySize + 1
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val dur = maxOf(1L, e.eventTime - first)
                val rate = events * 1000L / dur
                val verdict = if (maxGap > 50L) "Houve falha: intervalo grande." else "Resposta estável."
                result = "Amostras por segundo: $rate\nMaior intervalo: $maxGap ms\n$verdict"
            }
        }
        invalidate()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(0xFF1F2937.toInt())
        canvas.drawPath(path, line)
        var y = 26f * dens
        for (l in result.split('\n')) {
            canvas.drawText(l, 12f * dens, y, txt)
            y += 19f * dens
        }
    }
}
