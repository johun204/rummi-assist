package com.johun.rummiassist

import com.johun.rummiassist.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class PlannerTest {
    companion object {
        fun k(s: String) = if (s == "J") TileKind.JOKER else TileKind.of(TileColor.entries.first { it.code == s[0] }, s.drop(1).toInt())
        fun row(s: String) = s.split(" ").filter { it.isNotEmpty() }.map(::k)
        fun board(s: String) = s.split("|").map(::row).filter { it.isNotEmpty() }
        const val T = Planner.TILE_MS
        const val G = Planner.GROUP_MS

        /** 계획을 Planner 와 무관하게 그대로 따라 해 본다. 매 순간 모든 묶음을 규칙으로 검사해 "멈춰도 됨"과 비교한다. */
        fun replay(board: List<List<TileKind>>, hand: List<TileKind>, plan: Planner.Plan, already: Boolean = false) {
            val kinds = board.flatten() + hand; val n = board.flatten().size
            var id = 0
            val pos = HashMap<Int, Pair<Int, Int>>() // 타일 → (줄, 칸)
            board.forEachIndexed { r, row -> row.indices.forEach { pos[id++] = r to it } }
            var nextRow = board.size
            fun groups(): List<List<Int>> = pos.entries.groupBy { it.value.first }.values.flatMap { row ->
                val out = ArrayList<ArrayList<Int>>(); var prev = Int.MIN_VALUE
                for (e in row.sortedBy { it.value.second }) { if (e.value.second != prev + 1) out += ArrayList<Int>(); out.last() += e.key; prev = e.value.second }
                out }
            var ms = 0
            for (d in plan.drags) {
                assertTrue("묶음 전체가 아님", d.tiles.size == 1 || d.tiles in groups())
                ms += if (d.tiles.size > 1) G else T
                d.tiles.forEach { pos.remove(it) }
                val to = if (d.anchor == null) nextRow++ to 0 else pos[d.anchor]!!.let { it.first to it.second + if (d.right) 1 else -d.tiles.size }
                d.tiles.forEachIndexed { i, t ->
                    val p = to.first to to.second + i
                    assertFalse("이미 타일이 있는 칸", p in pos.values); pos[t] = p
                }
                val ok = groups().all { g -> Solver.isValidSet(g.map { kinds[it] }) } && (already || pos.keys.any { it >= n })
                assertEquals("멈춰도 된다는 표시가 틀림", ok, d.safe)
                assertEquals(groups().toSet(), d.after.toSet())
            }
            if (plan.drags.isNotEmpty()) assertTrue("끝이 무효", plan.drags.last().safe)
            assertEquals(plan.ms, ms)
            assertEquals(plan.handPlayed, pos.keys.count { it >= n })
            assertTrue((0 until n).all { it in pos })
        }

        /** 작은 덱에서 뽑은 판과 손패 */
        fun small(rnd: Random, sets: Int, hand: Int): Pair<List<List<TileKind>>, List<TileKind>> {
            val deck = (TileColor.entries.take(3).flatMap { c -> (1..7).flatMap { v -> List(2) { TileKind.of(c, v) } } } + TileKind.JOKER).shuffled(rnd).toMutableList()
            val b = ArrayList<List<TileKind>>()
            repeat(sets) {
                val c = TileColor.entries[rnd.nextInt(3)]; val v = rnd.nextInt(1, 6)
                val s = if (rnd.nextInt(3) > 0) (0 until rnd.nextInt(3, 6)).filter { v + it <= 7 }.map { TileKind.of(c, v + it) } else TileColor.entries.take(3).map { TileKind.of(it, v) }
                val tmp = deck.toMutableList()
                if (s.size >= 3 && s.all { tmp.remove(it) }) { deck.clear(); deck += tmp; b += s }
            }
            return b to deck.take(hand)
        }
    }

    /**
     * Planner 와 별개인 전수탐색: 규칙에 맞는지 따지지 않고 가능한 끌기를 하나씩 모두 해 본다.
     * 끌기 = 아무 타일 한 장, 또는 붙어 있는 묶음 전체 → 새 자리, 또는 아무 묶음의 양옆(칸이 비어 있으면).
     * 시간(ms)별 최대 장수. -1 = 끝낼 수 없음.
     */
    private fun brute(board: List<List<TileKind>>, hand: List<TileKind>, budget: Int, already: Boolean): Int {
        val all = (board.flatten() + hand).distinct(); val names = all.map { ('a' + all.indexOf(it)) }
        fun enc(l: List<TileKind>) = String(CharArray(l.size) { names[all.indexOf(l[it])] })
        val okCache = HashMap<String, Boolean>()
        fun ok(g: String) = okCache.getOrPut(g) { Solver.isValidSet(g.map { all[it - 'a'] }) }
        fun bad(rows: List<String>) = rows.sumOf { r -> r.split('.').count { it.isNotEmpty() && !ok(it) } }
        var best = -1
        val layers = java.util.TreeMap<Int, HashSet<Pair<List<String>, String>>>()
        val done = HashSet<Pair<List<String>, String>>()
        fun visit(cost: Int, rows: List<String>, h: String) {
            if (cost > budget) return
            val left = (budget - cost) / T; val b = bad(rows)
            if (b == 0 && (already || h.length < hand.size)) best = maxOf(best, hand.size - h.length)
            if (left == 0 || b > 3 * left || hand.size - h.length + minOf(left, h.length) <= best) return
            val key = rows.sorted() to h
            if (key !in done) layers.getOrPut(cost) { HashSet() } += key
        }
        visit(0, board.map(::enc), String(enc(hand).toCharArray().apply { sort() }))
        fun drops(cost: Int, rows: List<String>, piece: String, h: String) {
            visit(cost, rows + piece, h)
            for ((i, r) in rows.withIndex()) {
                val pad = ".".repeat(piece.length); val s = "$pad$r$pad"
                val spots = HashSet<Int>()
                for (c in r.indices) if (r[c] != '.') {
                    if (c == 0 || r[c - 1] == '.') spots += c // 왼쪽에 붙임(pad 때문에 시작 칸 = c)
                    if (c == r.length - 1 || r[c + 1] == '.') spots += c + 1 + piece.length
                }
                for (a in spots) if (s.substring(a, a + piece.length).all { it == '.' })
                    visit(cost, rows.toMutableList().also { it[i] = s.replaceRange(a, a + piece.length, piece).trim('.') }, h)
            }
        }
        while (layers.isNotEmpty()) {
            val (cost, states) = layers.pollFirstEntry()
            for (st in states) if (done.add(st)) {
                val (rows, h) = st
                for (x in h.toSet()) drops(cost + T, rows, x.toString(), h.replaceFirst(x.toString(), ""))
                for ((i, r) in rows.withIndex()) {
                    fun without(a: Int, n: Int) = rows.toMutableList().also { it[i] = r.replaceRange(a, a + n, ".".repeat(n)).trim('.') }.filter { it.isNotEmpty() }
                    for (c in r.indices) if (r[c] != '.') {
                        drops(cost + T, without(c, 1), r[c].toString(), h)
                        if (c == 0 || r[c - 1] == '.') { val e = r.indexOf('.', c).let { if (it < 0) r.length else it }; if (e - c > 1) drops(cost + G, without(c, e - c), r.substring(c, e), h) }
                    }
                }
            }
        }
        return best
    }

    private fun compare(seeds: IntRange, budgets: List<Int>, make: (Random) -> Triple<List<List<TileKind>>, List<TileKind>, Boolean>) {
        var total = 0; var less = 0; var grp = 0
        for (seed in seeds) {
            val (b, h, already) = make(Random(seed))
            for (ms in budgets) {
                val p = Planner(b, h).solve(ms, already = already, millis = 60000)
                if (p != null) { replay(b, h, p, already); assertTrue(p.ms <= ms); if (p.drags.any { it.tiles.size > 1 }) grp++ }
                val got = p?.handPlayed ?: -1; val want = brute(b, h, ms, already)
                total++
                assertTrue("규칙상 불가능한 장수 $got > $want $b $h", got <= want)
                if (got < want) { less++; println("LESS seed=$seed ms=$ms board=$b hand=$h got=$got want=$want") }
            }
        }
        println("exhaustive: $total 비교, 덜 냄 $less, 묶음 끌기를 쓴 계획 $grp")
        assertEquals(0, less)
    }

    private val more = System.getenv("EXH")?.toInt() ?: 1

    @Test fun matchesExhaustive() = compare(1..60 * more, listOf(2 * T, 2 * T + G)) { r -> small(r, 3, 4).let { Triple(it.first, it.second, false) } }

    @Test fun matchesExhaustiveDeep() = compare(1001..1000 + 40 * more, listOf(3 * T, 4 * T, 3 * T + G)) { r -> small(r, 2, 3).let { Triple(it.first, it.second, false) } }

    /** 이번 턴에 이미 손패를 냈고 판이 깨져 있을 때: 더 내지 못해도 판을 고치는 계획이 나와야 한다. */
    @Test fun repairsBrokenBoard() = compare(1..60 * more, listOf(T, 2 * T, 3 * T, 4 * T)) { r ->
        val (b, h) = small(r, 2, 3)
        val rows = b.map { it.toMutableList() }.toMutableList<MutableList<TileKind>>()
        repeat(r.nextInt(1, 3)) { // 타일을 하나 빼서 따로 놓거나 다른 묶음 옆에 붙인다
            val from = rows.filter { it.size > 1 }.randomOrNull(r) ?: return@repeat
            val t = from.removeAt(if (r.nextBoolean()) 0 else from.size - 1)
            if (r.nextInt(3) == 0) rows.filter { it !== from }.randomOrNull(r)?.add(t) ?: rows.add(mutableListOf(t)) else rows.add(mutableListOf(t))
        }
        Triple(rows, h, true)
    }

    /** 사용자가 보낸 실제 화면들: 한도(끌기 수) 안에서 옛 버전보다 적게 내면 안 된다 */
    @Test fun realScreens() {
        for ((b, h, want) in listOf(
            Triple("J K11 B11|K8 O8 R8|R4 R5 R6 R7|K11 O11 B11|O3 K3 R3 B3|K4 K5 K6|O6 O7 O8|B5 B6 B7 B8 B9|O10 O11 O12 O13|K8 R8 B8|B3 B4 B5", "K5 K7 K13 K13 B1 B2 B9 B12 B12 O1 O10 R4 R7 R9 R11 R13", 6 to 5),
            Triple("O1 O2 O3 O4|B3 R3 K3|K12 B12 O12|R10 R11 R12|K9 B9 R9|R4 R5 R6 R7 R8|R10 O10 K10|B7 B8 B9 B10 B11|K1 B1 O1 R1|R13 O13 B13|R13 O13 K13|O5 O6 O7 O8", "K3 K10 O10 O11 R4", 9 to 3),
            Triple("O1 O2 O3 O4|B3 R3 K3|K12 B12 O12|K9 B9 R9|R4 R5 R6 R7 R8|R10 O10 K10|B7 B8 B9 B10|K1 B1 O1 R1|R13 O13 B13|R13 O13 K13|O5 O6 O7 O8|R10|R12|R11 O11 B11", "K3 K10 O10 R4", 6 to 2),
            Triple("K11 O11 B11 R11|B2 B3 B4 B5|K6 K7 K8", "K6 K9 B4 B7 O3 O8 O10 R3 R13 R13 O6", 6 to 1),
        )) {
            val bb = board(b); val hh = row(h); val p = Planner(bb, hh).solve(want.first * T, millis = 5000)!!
            replay(bb, hh, p); assertTrue("${p.handPlayed} < ${want.second}: $b", p.handPlayed >= want.second)
        }
    }
}
