package com.johun.rummiassist.core

/** 오른쪽 아래 버튼. 내 차례에만 밝다: 아무것도 안 냈으면 주황 +(뽑기), 냈으면 초록 ✓(턴 끝내기). */
class GameButton(val kind: Kind, val x: Int, val y: Int) {
    enum class Kind { DRAW, END }

    companion object {
        fun read(px: IntArray, w: Int, h: Int): GameButton? {
            val n = IntArray(2); val sx = LongArray(2); val sy = LongArray(2)
            for (y in (h * 0.55).toInt() until h) for (x in (w * 0.86).toInt() until w) {
                val c = px[y * w + x]; val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
                val k = if (r > 225 && g in 121..179 && b < 90) 0 else if (g > 190 && r < 130 && b in 91..199 && g - r > 90) 1 else continue
                n[k]++; sx[k] += x.toLong(); sy[k] += y.toLong()
            }
            val k = if (n[1] > n[0]) 1 else 0
            // 실제 캡처(높이 1248)에서 + 는 2405, ✓ 는 3386 픽셀. 흐린 버튼은 0
            if (n[k] < h * h * 0.0008) return null
            return GameButton(Kind.entries[k], (sx[k] / n[k]).toInt(), (sy[k] / n[k]).toInt())
        }
    }
}
