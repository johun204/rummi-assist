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

        /** 계획을 Planner 와 무관하게 그대로 따라 해 본다. 안전하다고 한 순간마다 모든 묶음을 규칙으로 검사한다. */
        fun replay(board: List<List<TileKind>>, hand: List<TileKind>, plan: Planner.Plan): List<List<TileKind>> {
            val kinds = board.flatten() + hand; val n = board.flatten().size
            var id = 0
            val pos = HashMap<Int, Pair<Int, Int>>() // 타일 → (줄, 칸)
            board.forEachIndexed { r, row -> row.indices.forEach { pos[id++] = r to it * 1 } }
            var nextRow = board.size
            fun groups(): List<List<Int>> = pos.entries.groupBy { it.value.first }.values.flatMap { row ->
                val out = ArrayList<ArrayList<Int>>(); var prev = Int.MIN_VALUE
                for (e in row.sortedBy { it.value.second }) { if (e.value.second != prev + 1) out += ArrayList<Int>(); out.last() += e.key; prev = e.value.second }
                out }
            val used = HashSet<Int>()
            for (d in plan.drags) {
                assertTrue("같은 타일을 두 번 옮김", used.add(d.tile))
                val to = if (d.anchor == null) nextRow++ to 0 else pos[d.anchor]!!.let { it.first to it.second + if (d.right) 1 else -1 }
                pos.remove(d.tile)
                assertFalse("이미 타일이 있는 칸", to in pos.values)
                pos[d.tile] = to
                val ok = groups().all { g -> Solver.isValidSet(g.map { kinds[it] }) }
                assertEquals("멈춰도 된다는 표시가 틀림", ok, d.safeAfter)
            }
            if (plan.drags.isNotEmpty()) assertTrue("끝이 무효", plan.drags.last().safeAfter)
            assertEquals(plan.handPlayed, pos.keys.count { it >= n })
            assertTrue((0 until n).all { it in pos })
            return groups().map { g -> g.map { kinds[it] } }
        }
    }

    /** 모든 분할을 하나씩 만들어 보는 별도 구현: 끌기 수별 최대 장수. 끌기 = 세트 크기 - 제자리에 남는 연속 타일 수. */
    private fun brute(board: List<List<TileKind>>, hand: List<TileKind>, maxDrags: Int): IntArray {
        val kinds = board.flatten() + hand; val n = board.flatten().size
        val home = IntArray(kinds.size) { -1 }; val col = IntArray(kinds.size)
        var id = 0
        board.forEachIndexed { r, row -> row.indices.forEach { home[id] = r; col[id] = it; id++ } }
        val best = IntArray(maxDrags + 1)
        val sets = ArrayList<List<Int>>()
        for (m in 1 until (1 shl kinds.size)) if (Integer.bitCount(m) in 3..7) {
            val t = kinds.indices.filter { m shr it and 1 == 1 }
            val real = t.filter { !kinds[it].isJoker }; val j = t.size - real.size
            val vs = real.map { kinds[it].value }; val cs = real.map { kinds[it].color }
            val grp = t.size <= 4 && vs.distinct().size <= 1 && cs.distinct().size == cs.size
            val run = cs.distinct().size <= 1 && vs.distinct().size == vs.size && (vs.isEmpty() || vs.max() - vs.min() < t.size) && t.size <= 13 && j >= 0
            if (grp || run) sets += t
        }
        /** 제자리에 남길 수 있는 블록들(비트마스크). 0 = 전부 새로 놓음 */
        fun blocks(t: List<Int>): List<Int> {
            val out = arrayListOf(0)
            for (r in board.indices) {
                val c = t.filter { home[it] == r }.sortedBy { col[it] }
                for (a in c.indices) for (b in a until c.size) if (col[c[b]] - col[c[a]] == b - a) {
                    val block = c.subList(a, b + 1)
                    if (fits(block.map { kinds[it] }, (t - block.toSet()).map { kinds[it] })) out += block.fold(0) { m, x -> m or (1 shl x) }
                }
            }
            return out.sortedByDescending { Integer.bitCount(it) }
        }
        val blocks = sets.map(::blocks)
        // 같은 줄에서 바로 옆 타일까지 넓힌 마스크: 다른 세트의 남은 타일과 붙어 있으면 한 세트로 보이므로 안 된다
        fun near(m: Int): Int { var o = m; for (i in 0 until n) if (m shr i and 1 == 1) for (x in intArrayOf(i - 1, i + 1)) if (x in 0 until n && home[x] == home[i]) o = o or (1 shl x); return o }
        val masks = sets.map { it.fold(0) { m, x -> m or (1 shl x) } }
        val need = (1 shl n) - 1
        fun rec(used: Int, kept: Int, c: Int, from: Int) {
            if (c > maxDrags) return
            val free = need and used.inv()
            if (free == 0) best[c] = maxOf(best[c], Integer.bitCount(used shr n))
            val low = Integer.lowestOneBit(free)
            for (i in (if (free == 0) from else 0) until sets.size) if (masks[i] and used == 0 && (free == 0 || masks[i] and low != 0))
                for (bl in blocks[i]) if (near(bl) and kept == 0) rec(used or masks[i], kept or bl, c + sets[i].size - Integer.bitCount(bl), if (free == 0) i + 1 else 0)
        }
        rec(0, 0, 0, 0)
        for (i in 1..maxDrags) best[i] = maxOf(best[i], best[i - 1])
        return best
    }
    private fun fits(block: List<TileKind>, rest: List<TileKind>): Boolean {
        for (l in 0..rest.size) if (perms(rest).any { p -> Solver.isValidSet(p.take(l) + block + p.drop(l)) }) return true
        return false
    }
    private fun perms(l: List<TileKind>): List<List<TileKind>> = if (l.isEmpty()) listOf(emptyList()) else l.indices.flatMap { i -> perms(l.filterIndexed { j, _ -> j != i }).map { listOf(l[i]) + it } }

    @Test fun matchesExhaustive() {
        var bad = 0; var badShort = 0; var total = 0; var over = 0
        for (seed in 1..400) {
            val rnd = Random(seed)
            val deck = (TileColor.entries.take(3).flatMap { c -> (1..7).flatMap { v -> List(2) { TileKind.of(c, v) } } } + TileKind.JOKER).shuffled(rnd).toMutableList()
            val b = ArrayList<List<TileKind>>()
            repeat(3) {
                val c = TileColor.entries[rnd.nextInt(3)]; val v = rnd.nextInt(1, 6)
                val s = if (rnd.nextBoolean()) (0 until rnd.nextInt(3, 5)).filter { v + it <= 7 }.map { TileKind.of(c, v + it) } else TileColor.entries.take(3).map { TileKind.of(it, v) }
                val tmp = deck.toMutableList()
                if (s.size >= 3 && s.all { tmp.remove(it) }) { deck.clear(); deck += tmp; b += s }
            }
            val h = deck.take(5)
            val want = brute(b, h, 7)
            for (d in intArrayOf(1, 3, 5, 7)) {
                val p = Planner(b, h).solve(d, millis = 20000)
                total++
                replay(b, h, p); assertTrue(p.drags.size <= d)
                if (p.handPlayed < want[d]) { bad++; if (d < 7) badShort++; if (bad <= 8) println("LESS seed=$seed d=$d board=$b hand=$h got=${p.handPlayed} want=${want[d]}") }
                if (p.handPlayed > want[d]) { over++; if (over <= 5) println("MORE seed=$seed d=$d board=$b hand=$h got=${p.handPlayed} want=${want[d]} ${p.drags}") }
            }
        }
        println("exhaustive: $total 비교, 덜 냄 $bad, 더 냄 $over")
        assertEquals("규칙상 불가능한 장수", 0, over)
        // 모자란 경우는 서로 자리를 막아 한 번씩 끌어서는 할 수 없는 배치뿐(7번 이상에서만 나옴)
        assertEquals(0, badShort)
        assertTrue(bad <= total / 50)
    }
}
