package com.johun.rummiassist.core

/**
 * 끌기 [maxDrags]번 안에 손패를 가장 많이 내는 순서를 찾는다(같은 장수면 끌기가 적은 쪽).
 *
 * 판은 "줄"의 목록이고, 줄은 이어 붙은 타일 묶음이다. 타일을 빼면 그 자리는 빈칸으로 남는다.
 * 깨진 묶음이 있으면 반드시 그것부터 고치고, 없을 때만 손패를 새로 낸다. 그래서 찾은 순서가 곧 안내 순서이고,
 * 깨진 묶음이 없는 순간이 "여기서 멈춰도 되는" 지점이다.
 */
class Planner(private val board: List<List<TileKind>>, private val hand: List<TileKind>) {
    /** tile 을 anchor 타일의 옆(right=true 면 오른쪽)에 놓는다. anchor 가 null 이면 빈 곳에 새로 놓는다. 번호는 판 → 손패 순. */
    data class Drag(val tile: Int, val anchor: Int?, val right: Boolean, val safeAfter: Boolean)
    class Plan(val drags: List<Drag>, val handPlayed: Int, val finished: Boolean)

    private val kinds = board.flatten() + hand
    private val boardSize = kinds.size - hand.size

    private class State(val rows: List<String>, val hand: String, val path: Step?, val drags: Int, val played: Int, val moved: Set<Char>)
    private class Step(val prev: Step?, val tile: Char, val anchor: Char?, val right: Boolean, val safe: Boolean)

    private var best: State? = null
    private var meldFrom = 0
    private var limit = 0
    private var deadline = 0L
    private var timedOut = false
    private val seen = HashMap<String, Int>()

    /** [firstMeld] 면 판은 건드리지 않고 손패만으로 30점 이상을 만든다. */
    fun solve(maxDrags: Int, firstMeld: Boolean = false, millis: Long = 300): Plan {
        deadline = System.nanoTime() + millis * 1_000_000
        meldFrom = if (firstMeld) 30 else 0
        var id = 0
        val rows = board.map { row -> String(CharArray(row.size) { (id++).toChar() }) }
        val start = State(if (firstMeld) emptyList() else rows, String(CharArray(hand.size) { (boardSize + it).toChar() }), null, 0, 0, emptySet())
        val most = mostPossible(firstMeld)
        if (most == 0) return Plan(emptyList(), 0, true)
        // 끌기 한도를 하나씩 늘려 가면, 시간이 모자라도 짧고 확실한 계획부터 남는다.
        for (n in 1..maxDrags) {
            limit = n; seen.clear()
            search(start)
            if (timedOut || best?.played == most) break
        }
        val out = ArrayList<Drag>()
        var s = best?.path
        while (s != null) { out += Drag(s.tile.code, s.anchor?.code, s.right, s.safe); s = s.prev }
        return Plan(out.reversed(), best?.played ?: 0, !timedOut)
    }

    /** 시간이 무한하면 낼 수 있는 장수. 여기에 닿으면 더 찾지 않는다. 판이 깨져 있어 풀 수 없으면 0. */
    private fun mostPossible(firstMeld: Boolean): Int {
        val (bc, bj) = counts(if (firstMeld) emptyList() else board.flatten())
        val (hc, hj) = counts(hand)
        return Solver.solve(bc, hc, bj, hj)?.handTiles ?: 0
    }

    private fun counts(tiles: List<TileKind>): Pair<Array<IntArray>, Int> {
        val a = Solver.emptyCounts()
        for (k in tiles) if (!k.isJoker) a[k.color!!.ordinal][k.value]++
        return a to tiles.count { it.isJoker }
    }

    private fun search(s: State) {
        if (timedOut || System.nanoTime() > deadline) { timedOut = true; return }
        val groups = s.rows.flatMapIndexed { r, row -> groupsOf(row).map { r to it } }
        val broken = groups.filter { (r, g) -> !valid(s.rows[r].substring(g)) }
        if (broken.isEmpty() && s.played > 0 && (meldFrom == 0 || s.rows.sumOf { points(it) } >= meldFrom)) {
            val b = best
            if (b == null || s.played > b.played || s.played == b.played && s.drags < b.drags) best = s
        }
        val left = limit - s.drags
        if (left < (broken.size + 1) / 2 || s.played + left <= (best?.played ?: 0)) return
        if (left == 0) return
        val key = key(s)
        val before = seen[key]
        if (before != null && before <= s.drags) return
        seen[key] = s.drags

        if (broken.isEmpty()) {
            for (x in distinct(s.hand)) {
                for ((r, g) in groups) attach(s, x, r, g)
                place(s, x, null, 0, true)
            }
            // 손패를 받을 자리를 먼저 비워 주는 이동
            if (meldFrom == 0) for ((r, g) in groups) for (i in g) for ((r2, g2) in groups) if (r2 != r || g2 != g) attach(s, s.rows[r][i], r2, g2)
            return
        }
        val (r, g) = broken.minBy { (r, g) -> g.last - g.first + if (s.rows[r].length > g.last - g.first + 1) 0 else 1 }
        val row = s.rows[r]
        // 고치는 법 1: 다른 타일을 데려와 붙인다
        for (x in distinct(s.hand)) attach(s, x, r, g)
        for (r2 in s.rows.indices) for (i in s.rows[r2].indices) if (s.rows[r2][i] != GAP && !(r2 == r && i in g)) attach(s, s.rows[r2][i], r, g)
        // 고치는 법 2: 이 묶음의 타일을 다른 묶음에 붙인다
        for (i in g) for ((r2, g2) in groups) if (r2 != r || g2 != g) attach(s, row[i], r2, g2)
    }

    /** x 를 묶음 양옆에 붙여 본다. */
    private fun attach(s: State, x: Char, r: Int, g: IntRange) {
        if (x in s.moved) return
        place(s, x, r, g.last, true)
        place(s, x, r, g.first, false)
    }

    private fun place(s: State, x: Char, r: Int?, at: Int, right: Boolean) {
        val fromHand = x in s.hand
        val rows = ArrayList(s.rows)
        var anchor: Char? = null
        if (r == null) rows += x.toString()
        else {
            val row = rows[r]
            anchor = row[at]
            val spot = if (right) at + 1 else at - 1
            val base = if (fromHand) row else row.replace(x, GAP)
            val placed = when {
                spot < 0 -> x + base
                spot >= base.length -> base + x
                row[spot] == GAP -> base.replaceRange(spot, spot + 1, x.toString())
                else -> return
            }
            val i = placed.indexOf(x)
            if (!possible(placed.substring(groupsOf(placed).first { i in it }))) return
            rows[r] = placed
        }
        if (!fromHand) for (k in rows.indices) if (k != r) { val j = rows[k].indexOf(x); if (j >= 0) rows[k] = rows[k].replaceRange(j, j + 1, GAP.toString()) }
        val clean = rows.map { it.trim(GAP) }.filter { it.isNotEmpty() }
        val safe = clean.all { row -> groupsOf(row).all { valid(row.substring(it)) } }
        search(State(clean, if (fromHand) s.hand.replace(x.toString(), "") else s.hand, Step(s.path, x, anchor, right, safe),
            s.drags + 1, s.played + if (fromHand) 1 else 0, s.moved + x))
    }

    private fun kind(c: Char) = kinds[c.code]
    private fun distinct(h: String) = h.toList().distinctBy { kind(it) }

    private fun key(s: State): String {
        fun code(c: Char): Char {
            if (c == GAP) return ' '
            val k = kind(c)
            return ((if (k.isJoker) 60 else k.color!!.ordinal * 14 + k.value) + (if (c in s.moved) 200 else 100)).toChar()
        }
        return s.rows.map { r -> String(CharArray(r.length) { code(r[it]) }) }.sorted().joinToString("|") + "/" +
            String(CharArray(s.hand.length) { code(s.hand[it]) }.apply { sort() })
    }

    private fun groupsOf(row: String): List<IntRange> {
        val out = ArrayList<IntRange>(2)
        var a = 0
        for (i in 0..row.length) if (i == row.length || row[i] == GAP) { if (i > a) out += a until i; a = i + 1 }
        return out
    }

    private fun valid(g: String) = g.length >= 3 && possible(g)

    /** 세 장 이상으로 늘리면 규칙에 맞는 세트가 될 수 있는 묶음인지. */
    private fun possible(g: String): Boolean {
        var first = -1; var run = true; var group = g.length <= 4; var colors = 0
        for (i in g.indices) {
            val k = kind(g[i])
            if (k.isJoker) continue
            if (first < 0) { first = i; if (k.value - i < 1 || k.value - i + g.length - 1 > 13) run = false }
            else {
                val f = kind(g[first])
                if (k.color != f.color || k.value - f.value != i - first) run = false
                if (k.value != f.value) group = false
            }
            val bit = 1 shl k.color!!.ordinal
            if (colors and bit != 0) group = false
            colors = colors or bit
        }
        return run || group
    }

    private fun points(g: String): Int {
        val i = g.indexOfFirst { !kind(it).isJoker }
        if (i < 0) return 0
        val same = g.filter { !kind(it).isJoker }.map { kind(it).value }.distinct().size == 1
        // 실제 타일이 한 장뿐이면 두 가지로 읽히므로 낮은 쪽으로 센다
        val asGroup = kind(g[i]).value * g.length
        val asRun = g.indices.sumOf { kind(g[i]).value - i + it }
        return if (g.count { !kind(it).isJoker } == 1) minOf(asGroup, asRun) else if (same) asGroup else asRun
    }

    private companion object { const val GAP = '￿' }
}
