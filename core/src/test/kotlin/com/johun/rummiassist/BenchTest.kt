package com.johun.rummiassist
import com.johun.rummiassist.core.*
import org.junit.Test
import kotlin.random.Random

/** 실제 게임처럼 만든 국면에서 재는 계산 속도와 장수, 조커 정책 비교. BENCH=150 또는 JOKER=400 으로 실행. */
class BenchTest {
    companion object {
    fun kinds(sol: Solution) = sol.sets.map { s -> s.map { it.kind } }
    fun counts(t: List<TileKind>): Pair<Array<IntArray>, Int> { val a = Solver.emptyCounts(); var j = 0; for (k in t) if (k.isJoker) j++ else a[k.color!!.ordinal][k.value]++; return a to j }

    /** 둘이 번갈아 최대한 내는 게임에서 뽑은 국면 */
    fun positions(n: Int, from: Int = 5000): List<Pair<List<List<TileKind>>, List<TileKind>>> {
        val out = ArrayList<Pair<List<List<TileKind>>, List<TileKind>>>(); var g = from
        while (out.size < n) {
            val rnd = Random(g++)
            val deck = (TileColor.entries.flatMap { c -> (1..13).flatMap { v -> List(2) { TileKind.of(c, v) } } } + List(2) { TileKind.JOKER }).shuffled(rnd).toMutableList()
            val hands = List(2) { MutableList(14) { deck.removeLast() } }; var board = listOf<List<TileKind>>()
            for (t in 0 until 60) {
                val h = hands[t % 2]; if (deck.isEmpty()) break
                if (board.size >= 3 && rnd.nextInt(6) == 0) out += board to h.toList()
                val use = h.filter { !it.isJoker || rnd.nextInt(8) == 0 }
                val (bc, bj) = counts(board.flatten()); val (hc, hj) = counts(use)
                val s = Solver.solve(bc, hc, bj, hj) ?: break
                if (s.handTiles == 0) { h += deck.removeLast(); continue }
                board = kinds(s); s.sets.flatten().filter { it.fromHand }.forEach { h.remove(it.kind) }
                if (h.isEmpty()) break
            }
        }
        return out.take(n)
    }

    }

    @Test fun bench() {
        val pos = positions((System.getenv("BENCH") ?: return).toInt())
        for ((b, h) in pos.take(40)) Planner(b, h.filter { !it.isJoker }).solve(18000) // JVM 예열
        for (d in intArrayOf(6, 8, 10)) for (limit in longArrayOf(300, 2000)) {
            var sum = 0; var cut = 0; val ms = ArrayList<Long>()
            for ((b, h0) in pos) {
                val h = h0.filter { !it.isJoker }
                val t = System.nanoTime(); val p = Planner(b, h).solve(d * Planner.TILE_MS, millis = limit); ms += (System.nanoTime() - t) / 1_000_000
                if (p != null) { PlannerTest.replay(b, h, p); sum += p.handPlayed; if (!p.finished) cut++ }
            }
            ms.sort()
            println("BENCH 끌기 $d, 계산 ${limit}ms: ${sum}장, 중앙 ${ms[ms.size / 2]}ms, 90% ${ms[ms.size * 9 / 10]}ms, 시간 부족 $cut/${pos.size}")
        }
    }

    /** 조커 정책끼리 시간 제한 없이 대결. 0=안 씀 1=이길 때만 2=항상 */
    @Test fun jokerPolicy() {
        val n = (System.getenv("JOKER") ?: return).toInt()
        for ((p, q) in listOf(2 to 2, 0 to 2, 1 to 2, 1 to 0)) {
            var a = 0; var b = 0; var none = 0
            for (g in 0 until n) {
                val rnd = Random(9000 + g / 2)
                val deck = (TileColor.entries.flatMap { c -> (1..13).flatMap { v -> List(2) { TileKind.of(c, v) } } } + List(2) { TileKind.JOKER }).shuffled(rnd).toMutableList()
                val hands = List(2) { MutableList(14) { deck.removeLast() } }; val melded = BooleanArray(2); var board = listOf<List<TileKind>>(); var idle = 0
                val pol = if (g % 2 == 0) intArrayOf(p, q) else intArrayOf(q, p) // 같은 패로 자리를 바꿔 두 번
                var winner = -1; var t = 0
                while (winner < 0 && idle < 4 && t < 400) {
                    val w = t++ % 2; val h = hands[w]
                    fun go(j: Boolean): Solution? {
                        val (hc, hj) = counts(h.filter { j || !it.isJoker })
                        if (!melded[w]) return Solver.solve(Solver.emptyCounts(), hc, 0, hj, wCount = 1, wValue = 1000, jokerValue = true)?.takeIf { it.handValue >= 30 }
                        val (bc, bj) = counts(board.flatten()); return Solver.solve(bc, hc, bj, hj)
                    }
                    var s = go(pol[w] == 2)
                    if (pol[w] == 1) go(true)?.let { if (it.handTiles == h.size) s = it }
                    val x = s
                    if (x == null || x.handTiles == 0) { if (deck.isEmpty()) idle++ else h += deck.removeLast(); continue }
                    idle = 0; board = (if (melded[w]) emptyList() else board) + kinds(x); melded[w] = true
                    x.sets.flatten().filter { it.fromHand }.forEach { h.remove(it.kind) }
                    if (h.isEmpty()) winner = w
                }
                if (winner < 0) none++ else if (pol[winner] == p && (g % 2 == 0) == (winner == 0)) a++ else b++
            }
            println("JOKER 정책$p 대 정책$q: $a 승 $b 패 무 $none")
        }
    }
}
