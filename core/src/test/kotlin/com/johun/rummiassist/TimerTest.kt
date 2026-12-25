package com.johun.rummiassist

import com.johun.rummiassist.core.GameButton
import com.johun.rummiassist.core.TimerReader
import com.johun.rummiassist.core.TurnClock
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** 아바타 위 남은 시간 숫자 읽기. tm_* = 타이머(큰 숫자), pl_* = 같은 글꼴의 장수 숫자(작음) */
class TimerTest {
    private val dir = File(javaClass.getResource("/timer")!!.toURI())
    private fun samples() = dir.listFiles()!!.filter { it.name.endsWith(".png") }.sortedBy { it.name }.map { f ->
        val label = f.name.split('_')[1]
        val img = loadImg("timer/${f.name}")
        Triple(f.name, label, img)
    }
    private fun glyphs(img: Img) = TimerReader.digits(img.px, img.w, img.h, 0, 0, img.w, img.h, 15, 70)

    @Test fun generate() {
        if (System.getenv("GEN") == null) return
        val sums = HashMap<Int, FloatArray>(); val asp = HashMap<Int, Float>(); val n = HashMap<Int, Int>()
        for ((name, label, img) in samples()) {
            val gs = glyphs(img)
            check(gs.size == label.length) { "$name: ${gs.size} glyphs vs '$label'" }
            for ((g, ch) in gs.zip(label.toList())) {
                val d = ch - '0'
                val s = sums.getOrPut(d) { FloatArray(g.grid.size) }
                for (i in s.indices) s[i] += g.grid[i]
                asp[d] = (asp[d] ?: 0f) + g.aspect; n[d] = (n[d] ?: 0) + 1
            }
        }
        val lines = sums.keys.sorted().map { d ->
            val c = n.getValue(d)
            "$d ${"%.3f".format(asp.getValue(d) / c)} " + sums.getValue(d).joinToString("") { ('a' + Math.round(it / c * 15)).toString() }
        }
        println("digits: ${n.toSortedMap()}")
        val f = File("src/main/kotlin/com/johun/rummiassist/core/TimerTemplates.kt")
        val src = f.readText()
        val start = src.indexOf("DATA = \"\"\"") + 10
        f.writeText(src.substring(0, start) + "\n" + lines.joinToString("\n") + "\n" + src.substring(src.indexOf("\"\"\"", start)))
    }

    @Test fun readsAllSamples() {
        for ((name, label, img) in samples()) {
            val v = TimerReader.readDigits(img.px, img.w, img.h, 0, 0, img.w, img.h, 15, 70)
            assertEquals(name, label.toInt(), v)
        }
    }

    /** 실제 화면 크기에서: 캡처 s1(타이머 없음)에 타이머 조각을 원래 자리에 붙여 넣고 전체 화면 읽기 */
    @Test fun readsFullScreen() {
        val base = loadImg("s1.png")
        assertEquals(null, TimerReader.read(base.px, base.w, base.h))
        for ((name, label, img) in samples().filter { it.first.startsWith("tm_") }) {
            val s = Img(base.px.clone(), base.w, base.h)
            for (y in 0 until img.h) for (x in 0 until img.w) s.px[(1045 + y) * s.w + 100 + x] = img.px[y * img.w + x]
            assertEquals(name, label.toInt(), TimerReader.read(s.px, s.w, s.h))
            // 다른 해상도
            val sc = scaled(s, 0.75)
            assertEquals("$name x0.75", label.toInt(), TimerReader.read(sc.px, sc.w, sc.h))
        }
    }

    /** 내 아바타 둘레의 색 고리: s2·s3 은 내 차례, s1·s4 는 상대 차례 */
    @Test fun ringShowsMyTurn() {
        for ((name, mine) in mapOf("s1.png" to false, "s2.png" to true, "s3.png" to true, "s4.png" to false)) for (f in listOf(1.0, 0.75, 1.3)) {
            val s = scaled(loadImg(name), f)
            assertEquals("$name x$f", mine, TimerReader.myTurn(s.px, s.w, s.h))
        }
    }

    /** 온라인 대전 캡처에서 잘라낸 오른쪽 아래 버튼(1700,700)을 원래 자리에 붙여 읽는다 */
    @Test fun readsButtons() {
        val base = loadImg("s1.png")
        for ((name, want) in listOf("draw" to GameButton(GameButton.Kind.DRAW, 1816, 895), "end" to GameButton(GameButton.Kind.END, 1808, 1068), "none" to null)) {
            val b = loadImg("button/$name.png"); val s = Img(base.px.clone(), base.w, base.h)
            for (y in 0 until b.h) for (x in 0 until b.w) s.px[(700 + y) * s.w + 1700 + x] = b.px[y * b.w + x]
            for (f in listOf(1.0, 0.75, 1.3)) {
                val i = scaled(s, f); val got = GameButton.read(i.px, i.w, i.h)
                assertEquals("$name x$f", want?.kind, got?.kind)
                if (want != null) { assertEquals(want.x * f, got!!.x.toDouble(), 6.0); assertEquals(want.y * f, got.y.toDouble(), 6.0) }
            }
        }
        for ((name, mine) in mapOf("s1.png" to false, "s2.png" to true, "s3.png" to true, "s4.png" to false)) loadImg(name).let { assertEquals(name, mine, GameButton.read(it.px, it.w, it.h) != null) }
    }

    @Test fun clockNeverJumpsBack() {
        val c = TurnClock(); var t = 0L
        c.update(false, null, t)
        assertEquals(true, c.update(true, null, 1000)); assertEquals(30.0, c.left(1000), 0.01)
        t = 16_000; c.update(true, 14, t); assertEquals(14.0, c.left(t), 0.01)
        // 5초 남았을 때 숫자를 못 읽어도 16초로 튀지 않는다
        t = 25_000; assertEquals(false, c.update(true, null, t)); assertEquals(5.0, c.left(t), 0.01)
        // 한 번 잘못 읽은 숫자는 버리고, 연달아 맞는 숫자는 받아들인다
        c.update(true, 11, 25_400); assertEquals(4.6, c.left(25_400), 0.01)
        c.update(true, 11, 25_800); assertEquals(11.0, c.left(25_800), 0.01)
        // 한 화면만 고리를 놓친 것은 턴이 끝난 게 아니다
        c.update(false, null, 26_000); assertEquals(false, c.update(true, null, 26_400))
        c.update(false, null, 27_000); c.update(false, null, 27_400); assertEquals(false, c.mine)
        // 새 턴: 숫자를 읽을 수 있는 기기이므로 안 보이는 동안은 16초 넘게 남은 것
        assertEquals(true, c.update(true, null, 40_000)); assertEquals(16.0, c.left(60_000), 0.01)
    }

    /** 턴 도중에 분석을 켜면 숫자가 나타나기 직전으로 본다 */
    @Test fun clockStartedMidTurn() { val c = TurnClock(); c.update(true, null, 5000); assertEquals(16.0, c.left(5000), 0.01) }
}
