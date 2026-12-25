package com.johun.rummiassist.core

import kotlin.math.abs

/** 내 차례인지와 남은 시간. 숫자가 약 16초부터만 보이는 판도 있어(온라인 대전은 처음부터) 턴 시작은 버튼과 아바타 고리로 안다. */
class TurnClock {
    var turnSeconds = 30
    var mine = false; private set
    private var start = 0L
    private var last: Int? = null
    private var lastAt = 0L
    private var prev: Pair<Int, Long>? = null
    private var off = 0
    private var first = true
    private var seenAt = 0L
    /** 이 기기에서 숫자를 읽은 적이 있는지. 있으면 "숫자가 안 보임 = 아직 16초 넘게 남음"을 믿는다. */
    private var digitsWork = false

    /** 새 턴이 시작됐으면 true */
    fun update(signal: Boolean, digits: Int?, now: Long): Boolean {
        if (now - seenAt > 40_000) { mine = false; first = true } // 분석을 껐다 켠 사이 턴이 지나갔다
        seenAt = now
        if (!signal && digits == null) { first = false; if (++off >= 2) mine = false; return false }
        off = 0
        val started = !mine
        if (started) {
            mine = true; last = null; prev = null
            // 턴 도중에 분석을 켰으면 언제 시작했는지 모르니 숫자가 나타나기 직전으로 본다
            start = if (first) now - (turnSeconds - DIGITS_FROM) * 1000L else now
        }
        first = false
        if (digits != null) {
            digitsWork = true
            val again = prev?.let { (d, t) -> abs(d - (now - t) / 1000.0 - digits) < 1.5 } == true
            val diff = digits - left(now)
            // 잠깐 잘못 읽은 숫자는 버리고(연달아 맞으면 받아들임), 한 번 읽은 뒤에는 늘어나지 않는다
            if (last == null || diff < 0 && diff > -2 || abs(diff) >= 2 && again) { last = digits; lastAt = now }
            prev = digits to now
        }
        return started
    }

    fun left(now: Long): Double {
        last?.let { return maxOf(0.0, it - (now - lastAt) / 1000.0) }
        val t = turnSeconds - (now - start) / 1000.0
        return maxOf(if (digitsWork) DIGITS_FROM.toDouble() else 0.0, t)
    }

    private companion object { const val DIGITS_FROM = 16 }
}
