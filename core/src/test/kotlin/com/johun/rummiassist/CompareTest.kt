package com.johun.rummiassist
import com.johun.rummiassist.core.*
import org.junit.Test
import kotlin.random.Random

/** 구버전(Advisor)과 새 Planner 를 같은 국면·같은 끌기 한도로 비교한다. */
class CompareTest {
    /** 실제 화면처럼 12칸 줄에 세트를 한 칸씩 띄워 놓는다. */
    private fun result(board: List<List<TileKind>>, hand: List<TileKind>): Recognizer.Result {
        val rows = ArrayList<ArrayList<Pair<Int, List<TileKind>>>>(); val ends = ArrayList<Int>()
        for (s in board) { val r = ends.indices.firstOrNull { ends[it] + s.size <= 19 } ?: run { rows += ArrayList<Pair<Int, List<TileKind>>>(); ends += 0; ends.lastIndex }
            rows[r] += ends[r] to s; ends[r] += s.size + 1 }
        val w = minOf(66, 1300 / 19); val h = (w * 1.48).toInt()
        fun t(k: TileKind, x: Int, y: Int, hd: Boolean) = DetectedTile(k, Rect(x, y, x + w, y + h), Rect(x + 20, y + 20, x + 45, y + 50), hd, 0.0)
        val sets = rows.flatMapIndexed { r, l -> l.map { (c, s) -> s.mapIndexed { i, k -> t(k, 320 + (c + i) * (w + 3), 130 + r * (h + 4), false) } } }
        val hd = hand.mapIndexed { i, k -> t(k, 380 + (i % 14) * 80, 1000 + i / 14 * 110, true) }
        return Recognizer.Result(sets.flatten() + hd, sets, 930, 1972, 1248)
    }
    private fun kinds(sol: Solution) = sol.sets.map { s -> s.map { it.kind } }
    private fun counts(t: List<TileKind>): Pair<Array<IntArray>, Int> { val a = Solver.emptyCounts(); var j = 0; for (k in t) if (k.isJoker) j++ else a[k.color!!.ordinal][k.value]++; return a to j }

    /** 둘이 번갈아 최대한 내는 게임에서 뽑은 국면 */
    private fun positions(n: Int): List<Pair<List<List<TileKind>>, List<TileKind>>> {
        val out = ArrayList<Pair<List<List<TileKind>>, List<TileKind>>>(); var g = 0
        while (out.size < n) {
            val rnd = Random(5000 + g++)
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

    @Test fun bench() {
        val pos = positions((System.getenv("BENCH") ?: return).toInt())
        println("국면 ${pos.size}개, 판 평균 ${pos.map { it.first.flatten().size }.average()}장, 손패 평균 ${pos.map { it.second.size }.average()}장")
        val ds = intArrayOf(6, 8, 10)
        for (d in ds) {
            var old = 0; var fast = 0; var slow = 0; var max = 0; var win = 0; var lose = 0; var oldZero = 0; var newZero = 0; var unf = 0; val ms = ArrayList<Long>()
            for ((b, h0) in pos) {
                val h = h0.filter { !it.isJoker }
                val o = Advisor.tilesWithin(Advisor.advise(result(b, h), true, false, d), d)
                val t = System.nanoTime(); val p = Planner(b, h).solve(d, millis = 300); ms += (System.nanoTime() - t) / 1_000_000
                PlannerTest.replay(b, h, p)
                val q = Planner(b, h).solve(d, millis = 3000); if (!q.finished) unf++
                val (bc, bj) = counts(b.flatten()); val (hc, _) = counts(h)
                max += Solver.solve(bc, hc, bj, 0)!!.handTiles
                old += o; fast += p.handPlayed; slow += q.handPlayed
                if (p.handPlayed > o) win++; if (p.handPlayed < o) { lose++; if (lose < 3) println("  LOSE d=$d old=$o new=${p.handPlayed} slow=${q.handPlayed} $b / $h") }
                if (o == 0) oldZero++; if (p.handPlayed == 0) newZero++
            }
            ms.sort()
            println("BENCH 끌기 $d: 구 ${old}장 | 신(0.3초) $fast | 신(3초) $slow | 무제한 상한 $max | 신이 더 냄 $win, 덜 냄 $lose | 0장: 구 $oldZero 신 $newZero | 중앙 ${ms[ms.size/2]}ms 90% ${ms[ms.size*9/10]}ms 3초 미완 $unf")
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

    @Test fun userShots() {
        val shots = linkedMapOf(
            "#5" to ("K6 K7 K8 K9|R11 R12 R13|B10|O10|B1 B2 B3 B4|B4 B5 B6 B7|K8 R8 O8|O1 R1 K1|B7 R7 O7|R1 J R3 R4 R5|K10|R4 R5|R3" to "B9 O12 K3 R10 B9 R11"),
            "#6" to ("J K11 B11|K8 O8 R8|R4 R5 R6 R7|K11 O11 B11|O3 K3 R3 B3|K4 K5 K6|O6 O7 O8|B5 B6 B7 B8 B9|O10 O11 O12 O13|K8 R8 B8|B3 B4 B5" to "K5 K7 K13 K13 B1 B2 B9 B12 B12 O1 O10 R4 R7 R9 R11 R13"),
            "#12" to ("O1 O2 O3 O4|B3 R3 K3|K12 B12 O12|R10 R11 R12|K9 B9 R9|R4 R5 R6 R7 R8|R10 O10 K10|B7 B8 B9 B10 B11|K1 B1 O1 R1|R13 O13 B13|R13 O13 K13|O5 O6 O7 O8" to "K3 K10 O10 O11 R4"),
            "#14" to ("O1 O2 O3 O4|B3 R3 K3|K12 B12 O12|K9 B9 R9|R4 R5 R6 R7 R8|R10 O10 K10|B7 B8 B9 B10|K1 B1 O1 R1|R13 O13 B13|R13 O13 K13|O5 O6 O7 O8|R10|R12|R11 O11 B11" to "K3 K10 O10 R4"),
            "#15" to ("K11 O11 B11 R11|B2 B3 B4 B5|K6 K7 K8" to "K6 K9 B4 B7 O3 O8 O10 R3 R13 R13 O6"))
        for ((n, bh) in shots) {
            val b = PlannerTest.board(bh.first); val h = PlannerTest.row(bh.second); val all = b.flatten() + h
            for (d in intArrayOf(6, 9)) {
                val a = Advisor.advise(result(b, h), true, false, d)
                val p = Planner(b, h).solve(d, millis = 3000); PlannerTest.replay(b, h, p)
                println("USER $n 끌기$d: 구 ${Advisor.tilesWithin(a, d)}장(전체 ${a.handPlayed}/${a.moves.size}번) 신 ${p.handPlayed}장/${p.drags.size}번: " +
                    p.drags.joinToString(" ") { "${all[it.tile]}→${it.anchor?.let { x -> all[x] } ?: "새"}${if (it.safeAfter) "✓" else ""}" })
            }
        }
    }
}
