package com.johun.rummiassist

import com.johun.rummiassist.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class GuideTest {
    private fun tile(s: String, cx: Int, cy: Int, hand: Boolean = false, w: Int = 109): DetectedTile {
        val h = w * 160 / 109; val r = Rect(cx - w / 2, cy - h / 2, cx - w / 2 + w, cy - h / 2 + h)
        return DetectedTile(PlannerTest.k(s), r, r, hand, 0.0)
    }
    private fun hand(s: String) = s.split(" ").filter { it.isNotEmpty() }.mapIndexed { i, x -> tile(x, 447 + i % 10 * 119, 1005 + i / 10 * 155, true) }
    /** 줄마다 "칸:세트" 를 | 로 구분. 실제 캡처의 간격(114.5)과 줄 위치 */
    private fun desk(rows: List<String>, hand: String, pitch: Double = 114.5, w: Int = 109, x0: Int = 367, y0: Int = 220, dy: Int = 173) = Desk(
        rows.flatMapIndexed { r, l -> l.split("|").filter { it.isNotBlank() }.flatMap { p ->
            val (c, s) = p.split(":"); s.trim().split(" ").mapIndexed { i, x -> tile(x, (x0 + (c.trim().toInt() + i) * pitch).toInt(), y0 + r * dy, w = w) } } },
        hand(hand), 930, 1972, 1248, pitch)

    // ---- 실제 화면 사례

    /** 2026-11-06: 완성된 세트를 통째로 옮기라고 하던 화면(이미 손패를 몇 장 늘어놓은 판) */
    @Test fun noPointlessRelocation() {
        val d = desk(listOf("0:K6 K7 K8 K9|5:R11 R12 R13|9:B10|11:O10", "0:B1 B2 B3 B4|5:B4 B5 B6 B7", "0:K8 R8 O8|5:O1 R1 K1|9:B7 R7 O7", "0:R1 J R3 R4 R5|6:K10|8:R4 R5|11:R3"), "B9 O12 K3 J R10 B9 R11")
        val t = Turn(Guide(3000), d).play()
        println("relocation: ${t.moves.map { it.text }} ${t.view.text}")
        assertTrue(d.valid()); assertTrue(d.hand.size < 7)
        assertTrue("이동이 너무 많음", t.moves.size <= 9)
        assertTrue("조커를 씀", d.hand.any { it.kind.isJoker })
    }

    /** 2026-11-07: 판이 꽉 차 보여도 B1 B2 는 B3 B4 B5 왼쪽에 붙인다 */
    private fun fullBoard() = desk(listOf("0:J K11 B11|4:K8 O8 R8|8:R4 R5 R6 R7", "0:K11 O11 B11|4:O3 K3 R3 B3|9:K4 K5 K6", "0:O6 O7 O8|5:B5 B6 B7 B8 B9", "0:O10 O11 O12 O13|5:K8 R8 B8|9:B3 B4 B5"),
        "K5 K7 K13 K13 B1 B2 B9 B12 B12 O1 O10 R4 R7 R9 R11 R13 J")
    @Test fun fullBoardStillPlays() {
        val d = fullBoard(); val t = Turn(Guide(3000), d).play()
        println("full: ${t.moves.map { it.text }} ${t.view.text}")
        assertTrue(d.valid()); assertTrue(17 - d.hand.size >= 5)
        assertTrue(t.moves.any { it.text == "파랑 2 → 파랑 3 왼쪽" })
    }

    /** 2026-11-07: 한 장 옮기자 게임이 판을 줄여도 같은 계획을 이어 간다(Turn.play 가 "다음 것"이 그대로인지 검사) */
    @Test fun planSurvivesRescale() {
        val d = fullBoard()
        val t = Turn(Guide(3000), d).play { when (it) { 1 -> d.rescale(0.85, 120.0, 40.0); 3 -> d.rescale(0.9, 40.0, 30.0); 5 -> d.rescale(1.15, -90.0, -40.0) } }
        assertTrue(d.valid()); assertTrue(17 - d.hand.size >= 5)
        println("rescale: ${t.moves.size}번")
    }

    /** 2026-11-07: 빡빡한 판에서 멀쩡한 런 가운데를 먼저 빼라고 하던 화면 → 첫 이동은 손패 */
    @Test fun tightBoard() {
        val d = desk(listOf("3:O1 O2 O3 O4|8:B3 R3 K3|12:K12 B12 O12", "0:R10 R11 R12|4:K9 B9 R9|8:R4 R5 R6 R7 R8", "1:R10 O10 K10|5:B7 B8 B9 B10 B11|11:K1 B1 O1 R1", "1:R13 O13 B13|5:R13 O13 K13|9:O5 O6 O7 O8"),
            "K3 K10 O10 O11 R4", pitch = 91.5, w = 86, x0 = 355, y0 = 205, dy = 138)
        val t = Turn(Guide(3000), d).play()
        println("tight: ${t.moves.map { it.text }} ${t.view.text}")
        assertTrue(d.valid()); assertTrue(d.hand.size < 5)
        assertTrue(t.moves[0].from[0].cy > 930)
    }

    /** 2026-11-08: 판 오른쪽 끝의 K6 K7 K8 에는 K9 만 붙이면 된다 */
    @Test fun attachAtBoardEdge() {
        val d = desk(listOf("0:K11 O11 B11 R11", "4:B2 B3 B4 B5", "", "9:K6 K7 K8"), "K6 K9 B4 B7 O3 O8 O10 R3 R13 R13 O6")
        val t = Turn(Guide(3000), d).play()
        assertEquals(listOf("검정 9 → 검정 8 오른쪽"), t.moves.map { it.text })
        assertEquals("다 냈어요 — ✓를 누르세요", t.view.text)
    }

    /** 2026-12-25: 타일이 많아 축소된 판. 주황 5 를 마지막 줄 아래 틈에 놓으려다 계속 손패로 돌아오던 화면 */
    private fun shrunk() = desk(listOf("5:B4 O4 R4|9:K7 K8 K9", "1:B8 B9 B10|5:K5 K6 K7 K8|11:B9 B10 B11|15:K10 O10 R10", "1:K12 B12 R12|5:K1 K2 K3|10:O7 O8 O9|15:K11 K12 K13",
        "4:O10 O11 O12 O13|9:R1 R2 R3 R4 R5|15:R7 R8 R9", "0:R7 R8 R9 R10|5:R5 K5 O5|9:K13 B13 R13|14:K2 O2 B2", "0:O13 R13 B13|4:K11 O11 R11", "3:B6 R6 O6|15:O1 J O3"),
        "O5 B4 J B1", pitch = 64.75, w = 62, x0 = 414, y0 = 184, dy = 99)
    @Test fun shrunkBoardUsesFreeSpaceInside() {
        for (auto in listOf(false, true)) {
            val d = shrunk(); val g = Guide(3000).also { it.auto = auto }; val t = Turn(g, d, dragMs = if (auto) 700 else 2800).play()
            println("shrunk auto=$auto: ${t.moves.map { "${it.text} @${it.to[0].cx},${it.to[0].cy}" }}")
            assertTrue(d.valid()); println("shrunk 남은 손패 ${d.hand.map { it.kind }}"); assertTrue(d.hand.size < 4)
        }
    }

    /** 놓은 자리가 안 먹히면(손패로 돌아옴) 다른 빈 곳에 놓아 보고, 그래도 안 되면 되는 것만 하고 끝낸다 */
    @Test fun triesOtherSpots() {
        val d = desk(listOf("0:K6 K7 K8", "0:R4 R5 R6"), "B1 B2 B3 K2"); val g = Guide().also { it.auto = true }; val t = Turn(g, d); hand0 = 4
        val spots = ArrayList<Rect>()
        while (true) { t.look(); val a = g.takeAuto() ?: break; assertTrue(t.view.text, t.view.now!!.text == "파랑 1 → 빈 곳"); spots += a.to!!; t.now += 500 }
        println("spots: ${spots.map { "${it.cx},${it.cy}" }} ${g.pause}")
        assertEquals(Guide.SPOTS, spots.size); assertEquals("타일이 놓이지 않음", g.pause); assertNotNull("화살표 안내는 남아야 함", t.view.now); assertEquals("서로 다른 자리", spots.size, spots.distinct().size)
        // 두 번째 자리에서 놓이면 그대로 이어 간다
        val e = desk(listOf("0:K6 K7 K8", "0:R4 R5 R6"), "B1 B2 B3 K2"); val u = Turn(Guide().also { it.auto = true }, e); u.look(); u.guide.takeAuto()!!; u.now += 500
        assertEquals(GameButton.Kind.END, auto(u)); assertTrue(e.valid()); assertEquals(1, e.hand.size)
    }

    /** 내 차례 첫 화면부터 판이 깨져 보이면(타일을 잘못 읽음) 뽑지 않는다 */
    @Test fun neverDrawsOnMisreadBoard() {
        val d = desk(listOf("0:K6 K7 K8|5:O1|7:O3"), "R9 B5 K1"); val g = Guide().also { it.auto = true }; val t = Turn(g, d)
        for (i in 1..6) { t.now += 350; g.frame(d.result(), true, null, t.now, draw); assertNull(g.takeAuto()) }
    }

    // ---- 규칙

    @Test fun jokerOnlyToGoOut() {
        val keep = Turn(Guide(), desk(listOf("0:K6 K7 K8"), "J R1 B5 O9 K9")).play()
        assertEquals(listOf("검정 9 → 검정 8 오른쪽"), keep.moves.map { it.text })
        val out = desk(listOf("0:K6 K7 K8"), "J R1 R2 K9"); Turn(Guide(), out).play()
        assertTrue(out.valid()); assertEquals(0, out.hand.size)
        // 다 털 수 있어도 시간이 모자라면 쓰지 않는다
        val slow = desk(listOf("0:K6 K7 K8"), "J R1 R2 K9"); val g = Guide().also { it.clock.turnSeconds = 10 }; Turn(g, slow).play()
        assertTrue(slow.hand.any { it.kind.isJoker }); assertEquals(3, slow.hand.size)
    }

    @Test fun nothingToPlay() {
        val v = Turn(Guide(), desk(listOf("0:K6 K7 K8"), "R1 B5 O9")).look()
        assertEquals("뽑으세요", v.text); assertNull(v.now); assertFalse(v.canStop)
    }

    /** 타일을 끄는 동안(화면이 매번 다름)에도 화살표는 남아 있어야 한다 */
    @Test fun arrowStaysWhileDragging() {
        val d = desk(listOf("0:K6 K7 K8"), "K9 R1"); val t = Turn(Guide(), d); t.look(); val want = t.view.now!!.text
        val k9 = d.hand.first(); d.hand.remove(k9)
        for (i in 1..4) { t.now += 400; val r = Rect(500 + i * 60, 900 - i * 100, 609 + i * 60, 1060 - i * 100)
            val v = t.guide.frame(Recognizer.Result(d.result().tiles + k9.copy(rect = r, glyph = r, inHand = false), d.result().boardSets + listOf(listOf(k9.copy(rect = r, glyph = r, inHand = false))), 930, 1972, 1248), true, null, t.now)
            assertEquals(want, v.now?.text) }
    }

    /** 같은 타일이 세 장으로 읽히는 등 앞뒤가 안 맞는 화면에서는 아무것도 권하지 않는다 */
    @Test fun inconsistentScreen() = assertEquals("뽑으세요", Turn(Guide(), desk(listOf("0:K6 K7 K8|5:K6 K7 K8", "0:K6 K7 K8"), "K9 R1")).look().text)

    /** 이번 턴에 손패를 냈는데 내가 판을 깨 놓은 경우: 더 낼 것이 없어도 고치는 길을 안내한다 */
    @Test fun repairsWithoutPlaying() {
        val d = desk(listOf("0:K6 K7 K8", "0:R1 R2 R3 R4"), "K9 B13 O11")
        val t = Turn(Guide(), d); t.look(); d.follow(t.view.now!!); t.look()
        val r4 = d.board.first { it.kind.toString() == "R3" }
        d.board.remove(r4); d.board += r4.copy(rect = Rect(1200, 600, 1309, 760), glyph = Rect(1200, 600, 1309, 760))
        t.play()
        assertTrue(d.valid()); assertEquals("다 냈어요 — ✓를 누르세요", t.view.text)
    }

    @Test fun firstMeldUsesOnlyMyTiles() {
        var told = 0; val g = Guide().also { it.meldDone = false; it.onMeldDone = { told++ } }
        val d = desk(listOf("0:K6 K7 K8"), "K9 R9 B9 R1 O5 O6 O7 J")
        val t = Turn(g, d).play()
        println("meld: ${t.moves.map { it.text }}")
        assertTrue(d.valid()); assertEquals(6, t.moves.size)
        assertFalse(g.meldDone)
        // 턴이 넘어가면 등록 완료로
        repeat(3) { t.now += 400; g.frame(d.result(), false, null, t.now) }
        assertTrue(g.meldDone); assertEquals(1, told)
        // 30점이 안 되면 내지 않는다
        val low = Turn(Guide().also { it.meldDone = false }, desk(listOf("0:K6 K7 K8"), "K9 R1 R2 R3")).look()
        assertEquals("뽑으세요", low.text)
    }

    /** 멈출 수 있는 지점에서 다음 지점까지 시간이 모자라면 거기서 끝내라고 한다 */
    @Test fun stopsWhenShortOfTime() {
        val d = desk(listOf("0:K6 K7 K8", "0:R4 R5 R6"), "K9 R7 B1 B2 B3")
        val t = Turn(Guide(), d); t.look()
        d.follow(t.view.now!!); t.look(); assertTrue(t.view.canStop); assertNotNull(t.view.now)
        t.now += 27_000; t.look()
        assertEquals("시간이 없어요 — ✓를 누르세요", t.view.text); assertNull(t.view.now)
        // 이미 냈고 판이 유효하면, 시간이 다 돼도 뽑으라고 하지 않는다
        for (auto in listOf(false, true)) { t.guide.auto = auto; t.now += 5_000; t.look(); assertTrue(t.view.text, t.view.canStop) }
        val late = Turn(Guide().also { it.clock.turnSeconds = 4 }, desk(listOf("0:K6 K7 K8"), "K9")).look()
        assertEquals("뽑으세요", late.text)
    }

    // ---- 자동으로 내기

    private val draw = GameButton(GameButton.Kind.DRAW, 1816, 895)
    private val end = GameButton(GameButton.Kind.END, 1808, 1068)

    /** 자동으로 한 턴: 옮길 때마다 화면을 [look] 번 보고, 버튼을 누르면 끝낸다. 누른 버튼을 돌려준다. */
    private fun auto(t: Turn, look: Int = 5): GameButton.Kind? {
        while (true) {
            var act: Guide.Act? = null
            for (i in 1..look) {
                t.now += 350; t.view = t.guide.frame(t.desk.result(), true, null, t.now, if (t.desk.hand.size < hand0) end else draw)
                act = t.guide.takeAuto() ?: continue; break
            }
            val a = act ?: return null
            assertNull("확인 전에 또 함", t.guide.takeAuto())
            if (a.to == null) return listOf(draw, end).first { it.x == a.from.cx && it.y == a.from.cy }.kind
            assertEquals(1, t.view.now!!.from.size); assertEquals(t.view.now!!.from[0], a.from)
            t.desk.follow(t.view.now!!); t.moves += t.view.now!!; t.now += 250
        }
    }
    private var hand0 = 0

    @Test fun autoPlaysThenEndsTurn() {
        val d = desk(listOf("0:K3 K4 K5 K6 K7 K8", "0:R4 R5 R6"), "K5 R7 B1 B2 B3"); hand0 = 5
        val t = Turn(Guide().also { it.auto = true }, d); val from = t.now
        assertEquals(GameButton.Kind.END, auto(t))
        println("auto: ${t.moves.size}번, ${(t.now - from) / 1000.0}초, ${t.view.text}")
        assertTrue(d.valid()); assertEquals(0, d.hand.size); assertNull(t.guide.pause)
        // 예상한 판이 되면 화면을 한 번만 보고 다음으로 간다(옮기기 250 + 화면 350)
        assertTrue((t.now - from) <= t.moves.size * 600 + 2000)
        // 누른 직후에는 아무것도 하지 않는다
        t.now += 350; t.guide.frame(d.result(), true, null, t.now, end); t.now += 350; t.guide.frame(d.result(), true, null, t.now, end); assertNull(t.guide.takeAuto())
    }

    @Test fun autoDraws() {
        val d = desk(listOf("0:K6 K7 K8"), "R1 B5 O9"); hand0 = 3
        val t = Turn(Guide().also { it.auto = true }, d)
        assertEquals(GameButton.Kind.DRAW, auto(t)); assertEquals(0, t.moves.size)
        // 뽑은 타일이 보여도 턴이 넘어가기 전에 움직이지 않는다
        d.hand += tile("K9", 900, 1005, true)
        for (i in 1..4) { t.now += 350; t.guide.frame(d.result(), true, null, t.now, draw); assertNull(t.guide.takeAuto()) }
        // 버튼이 안 보이거나 자동이 꺼져 있으면 누르지 않는다
        for (on in listOf(true, false)) {
            val g = Guide().also { it.auto = on }; val u = Turn(g, desk(listOf("0:K6 K7 K8"), "R1 B5 O9"))
            for (i in 1..5) { u.now += 350; g.frame(u.desk.result(), true, null, u.now, if (on) null else draw); assertNull(g.takeAuto()) }
        }
    }

    /** 손패를 냈는데 판이 깨졌고 고칠 시간이 없으면, 뽑기도 턴 끝내기도 누르지 않는다 */
    @Test fun autoNeverEndsOnBrokenBoard() {
        val d = desk(listOf("0:K6 K7 K8"), "R1 B5 O9"); val g = Guide().also { it.auto = true }; val t = Turn(g, d); t.look()
        val r1 = d.hand.first(); d.hand.remove(r1); d.board += tile("R1", 1200, 600)
        for (b in listOf(draw, end)) for (i in 1..5) { t.now += 350; val v = g.frame(d.result(), true, null, t.now, b); assertFalse(v.canStop); assertNull(g.takeAuto()) }
    }

    /** 새 세트를 놓을 빈 칸이 없는 판: 붙일 것만 붙이고 턴을 끝낸다. 붙일 것도 없으면 뽑지 않고 사람에게 맡긴다. */
    @Test fun autoOnFullBoard() {
        val rows = listOf("0:K1 K2 K3 K4 K5 K6 K7 K8 K9 K10 K11 K12", "0:R1 R2 R3 R4 R5 R6 R7 R8 R9 R10 R11 R12", "0:O1 O2 O3 O4 O5 O6 O7 O8 O9 O10 O11 O12", "0:B1 B2 B3 B4|5:B6 B7 B8 B9 B10 B11 B12")
        val d = desk(rows, "B5 K6 R6 O6"); hand0 = 4; val t = Turn(Guide().also { it.auto = true }, d)
        assertEquals(GameButton.Kind.END, auto(t)); assertEquals(listOf("파랑 5"), t.moves.map { it.text.take(4) }); assertNull(t.guide.pause); assertTrue(d.valid())
        val e = desk(rows.dropLast(1) + "0:B1 B2 B3 B4 B5 B6 B7 B8 B9 B10 B11 B12", "K6 R6 O6"); hand0 = 3; val u = Turn(Guide().also { it.auto = true }, e)
        assertNull(auto(u)); assertEquals("빈 곳을 못 찾음", u.guide.pause)
    }

    @Test fun autoStops() {
        val d = desk(listOf("0:K6 K7 K8"), "K9 B1"); val g = Guide().also { it.auto = true }; val t = Turn(g, d)
        assertNull("상대 차례에 움직임", g.takeAuto())
        t.look()
        // 옮겨지지 않는 화면: 같은 이동은 두 번까지만, 두 번째는 다시 하는 것으로 알린다
        assertFalse(g.takeAuto()!!.retry); t.look(); assertTrue(g.takeAuto()!!.retry); t.look(); assertNull(g.takeAuto())
        assertEquals("같은 조작이 2 번 안 됨", g.pause); assertNotNull("화살표 안내는 남아야 함", t.view.now)
        // 다음 턴에는 다시 움직이고, 화면을 만지면 멈춘다
        repeat(3) { t.now += 400; g.frame(d.result(), false, null, t.now) }
        t.look(); assertNull(g.pause); g.pauseAuto("화면을 만짐"); assertNull(g.takeAuto())
        g.auto = false; t.look(); assertNull(g.takeAuto()); assertNotNull(t.view.now)
        // 멈출 수 있는 곳까지 갈 시간이 없으면 시작하지 않는다
        val late = Guide().also { it.auto = true; it.clock.turnSeconds = 3 }; Turn(late, d).look(); assertNull(late.takeAuto())
    }

    /** 고리와 숫자를 못 읽어도 버튼이 밝으면 내 차례 */
    @Test fun buttonMeansMyTurn() {
        val d = desk(listOf("0:K6 K7 K8"), "K9 B1"); val g = Guide(); val t = Turn(g, d)
        repeat(2) { t.now += 50; t.view = g.frame(d.result(), false, null, t.now, draw) }
        assertEquals("검정 9 → 검정 8 오른쪽", t.view.now?.text)
    }

    // ---- 무작위 판을 화살표대로

    @Test fun randomTurns() {
        var turns = 0; var moves = 0; var groups = 0; var played = 0
        for (seed in 1..150) {
            val r = Random(seed); val pitch = r.nextInt(50, 115); val w = (pitch / 1.045).toInt()
            val (b, h) = BenchTest.positions(1, seed * 100)[0]
            val cols = 1290 / pitch; val rows = ArrayList<String>(); var c = 99
            for (s in b) { if (c + s.size > cols) { rows += ""; c = 0 }; rows[rows.lastIndex] += "|$c:" + s.joinToString(" "); c += s.size + r.nextInt(1, 4) }
            val dy = (w * 1.53).toInt(); if (dy * rows.size > 790) continue
            val d = desk(rows, h.joinToString(" "), pitch.toDouble(), w, x0 = 380, y0 = 100 + w, dy = dy)
            val g = Guide(300); if (seed % 3 == 0) g.auto = true
            val t = Turn(g, d, dragMs = if (g.auto) 1200 else 2800).play { if (r.nextInt(4) == 0) d.rescale(0.95, 20.0, 5.0) }
            assertTrue("seed $seed 끝이 무효", d.valid())
            turns++; moves += t.moves.size; groups += t.moves.count { it.from.size > 1 }; played += h.size - d.hand.size
            if (g.auto) assertEquals(0, t.moves.count { it.from.size > 1 })
        }
        println("random: ${turns}턴, 이동 ${moves}번(묶음 $groups), 낸 손패 ${played}장")
    }
}
