package com.johun.rummiassist.core

/**
 * 남은 시간 안에 끝낼 수 있는 것 중 손패를 가장 많이 내는 끌기 순서를 찾는다(같은 장수면 빨리 끝나는 쪽).
 *
 * 판은 "줄"의 목록이고, 줄은 이어 붙은 타일 묶음(들)이다. 타일을 빼면 그 자리는 빈칸으로 남는다.
 * 한 번의 끌기는 타일 한 장, 또는 판에 붙어 있는 묶음 전체를 옮긴다(묶음의 일부만 끄는 것은 확인되지 않아 쓰지 않는다).
 * 깨진 묶음이 있으면 반드시 그중 하나를 고치고, 없을 때만 새로 벌인다. 그래서 찾은 순서가 곧 안내 순서이고,
 * 깨진 묶음이 없는 순간이 "여기서 멈춰도 되는" 지점이다.
 *
 * [board]: 줄마다 타일(null = 빈칸). 사이에 한 장을 놓으면 이어질 이웃 묶음만 한 줄에 함께 넣고, 나머지는 묶음마다 한 줄.
 * [room]: 줄마다 화면에서 왼쪽·오른쪽으로 비어 있는 칸 수. 다른 타일 위에 겹치지 않게 그만큼 비어 있을 때만 붙인다.
 * 붙인 뒤 옆 세트와 닿으면 게임이 옆 세트를 밀어 다시 한 칸을 띄운다고 본다.
 */
class Planner(
    private val board: List<List<TileKind?>>, private val hand: List<TileKind>,
    private val room: List<Pair<Int, Int>> = board.map { FREE to FREE },
    private val tileMs: Int = TILE_MS, private val groupMs: Int = GROUP_MS,
    /** false 면 빈 곳에 새로 놓지 않는다(판이 꽉 찼을 때) */
    private val newRows: Boolean = true,
) {
    /**
     * tiles 를 anchor 타일 바로 옆(right 면 오른쪽)에 놓는다. anchor 가 null 이면 빈 곳에 새로 놓는다.
     * 타일 번호는 판 → 손패 순. after 는 이 끌기 뒤 판의 묶음들, safe 는 그때 멈춰도 되는지.
     */
    class Drag(val tiles: List<Int>, val anchor: Int?, val right: Boolean, val safe: Boolean, val after: List<List<Int>>)
    /** safeNow: 아무것도 옮기지 않은 지금 멈춰도 되는지 */
    class Plan(val drags: List<Drag>, val handPlayed: Int, val ms: Int, val finished: Boolean, val safeNow: Boolean)

    private val kinds = board.flatten().filterNotNull() + hand
    private val boardSize = kinds.size - hand.size

    // ------------------------------------------------------------ 줄

    private class Row(val s: String, val left: Int, val right: Int) {
        val from: IntArray; val to: IntArray; val ok: BooleanArray; val can: BooleanArray
        val broken: Int
        val single: Int // 깨진 묶음 중 외톨이
        val fits: LongArray // 묶음마다 [왼쪽, 오른쪽]에 붙일 수 있는 타일 종류. -1 = 아직 계산 안 함
        val hash: Long
        init {
            var n = 0
            for (i in s.indices) if (s[i] != GAP && (i == 0 || s[i - 1] == GAP)) n++
            from = IntArray(n); to = IntArray(n); ok = BooleanArray(n); can = BooleanArray(n)
            var g = 0; var h = 1L
            for (i in s.indices) {
                h = (h xor s[i].code.toLong()) * -0x61c8864680b583ebL; h = h xor (h ushr 29)
                if (s[i] == GAP) continue
                if (i == 0 || s[i - 1] == GAP) from[g] = i
                if (i == s.length - 1 || s[i + 1] == GAP) to[g++] = i + 1
            }
            hash = (h xor (h ushr 32)) * -0x4b47d0c5a3a4c36dL
            for (i in 0 until n) { can[i] = possible(s, from[i], to[i]); ok[i] = can[i] && to[i] - from[i] >= 3 }
            broken = ok.count { !it }
            single = ok.indices.count { !ok[it] && to[it] - from[it] == 1 }
            fits = LongArray(2 * n) { -1 }
        }
        fun size(g: Int) = to[g] - from[g]
        fun fit(g: Int, right: Boolean): Long {
            val i = 2 * g + if (right) 1 else 0
            if (fits[i] < 0) {
                var m = 0L
                if (can[g]) for (k in 0..JOKER) {
                    val c = code(k)
                    if (if (right) possible(s, from[g], to[g], after = c) else possible(s, from[g], to[g], before = c)) m = m or (1L shl k)
                }
                fits[i] = m
            }
            return fits[i]
        }
    }

    private val rowCache = HashMap<String, Row>()
    private fun row(s: String, left: Int, right: Int): Row {
        val l = minOf(left, FREE); val r = minOf(right, FREE)
        return rowCache.getOrPut(s + (100 + l * 16 + r).toChar()) { Row(s, l, r) }
    }

    /** a 부터 n 칸을 비운다. 아무것도 안 남으면 null. */
    private fun take(row: Row, a: Int, n: Int): Row? {
        val s = row.s
        var from = 0; var to = s.length
        if (a == 0) { from = n; while (from < to && s[from] == GAP) from++ }
        if (from == to) return null
        if (a + n == to) { to = a; while (s[to - 1] == GAP) to-- }
        return if (from > 0 || to < s.length) row(s.substring(from, to), row.left + from, row.right + s.length - to)
        else row(s.replaceRange(a, a + n, GAPS.substring(0, n)), row.left, row.right)
    }

    /** at 칸 타일의 옆에 piece 를 붙인다. 자리가 없거나 규칙에 맞을 수 없는 묶음이 되면 null. */
    private fun put(row: Row, at: Int, right: Boolean, piece: String): Row? {
        val s = row.s; val n = piece.length
        val out = if (right && at == s.length - 1) {
            if (row.right < n) return null
            row(s + piece, row.left, maxOf(1, row.right - if (row.right == FREE) 0 else n))
        } else if (!right && at == 0) {
            if (row.left < n) return null
            row(piece + s, maxOf(1, row.left - if (row.left == FREE) 0 else n), row.right)
        } else {
            val a = if (right) at + 1 else at - n
            if (a < 0 || a + n > s.length) return null
            for (i in a until a + n) if (s[i] != GAP) return null
            row(s.replaceRange(a, a + n, piece), row.left, row.right)
        }
        val spot = if (!right && at == 0) 0 else if (right) at + 1 else at - n
        for (g in out.from.indices) if (spot >= out.from[g] && spot < out.to[g]) return if (out.can[g]) out else null
        return null
    }

    // ------------------------------------------------------------ 탐색 상태(되돌리며 쓴다)

    private val rows = ArrayList<Row?>()
    private val left = IntArray(JOKER + 1) // 남은 손패 [종류]
    private var handLeft = 0
    private var hash = 0L
    private var broken = 0
    private var single = 0
    private var holes = 0 // 메우면 양쪽이 이어지는 빈칸
    private var played = 0
    private var extra = 0 // 손패를 내는 것 말고 판을 정리하는 데 쓴 시간

    /** row -1 = 손패(cell 은 종류). to -1 = 빈 곳에 새 줄. toCell 은 옮길 타일을 빼낸 뒤의 줄에서 센다. */
    private class Step(val row: Int, val cell: Int, val n: Int, val to: Int, val toCell: Int, val right: Boolean)
    private val path = ArrayList<Step>()

    private var best: List<Step>? = null
    private var bestPlayed = -1
    private var most = 0
    private var budget = 0
    private var level = 0 // 판 정리에 쓸 수 있는 시간
    private var quota = 0 // 낼 수 있는 손패 수
    private var minPoints = 0
    private var already = false
    private var deadline = 0L
    private var nodes = 0
    private var stop = false
    private var timedOut = false

    /**
     * @param ms 남은 시간
     * @param minPoints 0 이 아니면 첫 등록: board 는 이번 턴에 내가 내려놓은 묶음만이고, 점수가 이 이상이어야 끝난 것
     * @param already 이번 턴에 손패를 이미 냈는지. 그러면 손패를 더 내지 않고 판만 고치는 계획도 된다
     * @param atLeast 손패를 이만큼 못 내면 계획이 아님
     * @param millis 계산에 쓸 시간
     * @return 시간 안에 끝낼 수 있는 계획. 없으면 null. drags 가 비어 있으면 지금 멈추는 것이 가장 좋다는 뜻
     */
    fun solve(ms: Int, minPoints: Int = 0, already: Boolean = false, atLeast: Int = if (already) 0 else 1, millis: Long = 300, useJoker: Boolean = true): Plan? {
        deadline = System.nanoTime() + millis * 1_000_000
        this.minPoints = minPoints; this.already = already; budget = ms
        val usable = if (useJoker) hand else hand.filter { !it.isJoker }
        most = mostPossible(usable) ?: return null
        if (most < atLeast) return null
        for ((b, r) in board.zip(room)) set(rows.size.also { rows += null }, row(String(CharArray(b.size) { b[it]?.let { k -> code(index(k)) } ?: GAP }), r.first, r.second))
        for (k in usable) { left[index(k)]++; handLeft++ }
        for (k in left.indices) hash += handHash(k) * left[k]
        bestPlayed = atLeast - 1
        // (판 정리 a 번, 손패 k 장) 한도를 쉬운 조합부터 넓혀 간다. 계산 시간이 모자라도 쉽고 확실한 계획부터 남는다.
        val step = if (groupMs <= ms) groupMs else tileMs
        val tries = (0..ms / step + 1).flatMap { a -> (0..minOf(most, ms / tileMs)).map { k -> a to k } }.sortedBy { (a, k) -> 2 * a + k }
        for ((a, k) in tries) {
            if (stop || timedOut) break
            if (k <= bestPlayed || (a - 1) * step + k * tileMs >= ms) continue
            pass++; level = minOf(a * step, ms - k * tileMs); quota = k
            search()
        }
        return best?.let { build(it) }
    }

    private fun mostPossible(hand: List<TileKind>): Int? {
        fun counts(t: List<TileKind>) = Solver.emptyCounts().also { a -> for (k in t) if (!k.isJoker) a[k.color!!.ordinal][k.value]++ }
        val b = kinds.take(boardSize)
        return Solver.solve(counts(b), counts(hand), b.count { it.isJoker }, hand.count { it.isJoker })?.handTiles
    }

    private fun set(i: Int, r: Row?) {
        rows[i]?.let { hash -= it.hash; broken -= it.broken; single -= it.single; holes -= it.from.size - 1 }
        rows[i] = r
        if (r != null) { hash += r.hash; broken += r.broken; single += r.single; holes += r.from.size - 1 }
    }

    private fun search() {
        if (stop || timedOut) return
        if (++nodes and 127 == 0 && System.nanoTime() > deadline) { timedOut = true; return }
        val time = played * tileMs + extra
        if (broken == 0 && played > bestPlayed && (minPoints == 0 || points() >= minPoints)) {
            best = ArrayList(path); bestPlayed = played
            if (played == most) stop = true
            if (played == quota) return
        }
        val moves = minOf(budget - time, (quota - played) * tileMs + level - extra) / tileMs
        // 깨진 묶음을 모두 고치는 데 적어도 필요한 끌기 수: 둘씩 합치거나 외톨이 셋을 두 번에 합치는 것이 가장 빠르고,
        // 빈칸을 메워 양쪽을 한꺼번에 잇는 만큼만 더 줄 수 있다
        val pairs = broken - single
        val need = maxOf((broken + 2) / 3, (if (single <= pairs) (broken + 1) / 2 else pairs + ((single - pairs) * 2 + 2) / 3) - holes)
        if (moves == 0 || need > moves || played + minOf(moves, handLeft) <= bestPlayed || quota <= bestPlayed) return
        val at = ((hash xor (hash ushr 32)).toInt() and Int.MAX_VALUE) % TABLE
        val mark = (pass.toLong() shl 32) or (Int.MAX_VALUE - extra).toLong()
        if (seenKey[at] == hash && seenVal[at] >= mark) return
        seenKey[at] = hash; seenVal[at] = mark

        if (broken > 0) return repair()
        if (played < quota) {
            for (x in left.indices) if (left[x] > 0) eachGroup { r, row, g -> attachHand(x, r, row, g) }
            if (newRows) for (x in left.indices) if (left[x] > 0) fromHand(x, -1, 0, true)
        }
        if (level - extra < tileMs) return
        eachGroup { r, row, g -> for (c in row.from[g] until row.to[g]) attachBoard(r, c, 1, except = g) }
    }

    /**
     * 깨진 묶음에 다른 타일을 데려오거나, 깨진 묶음의 타일을 다른 곳에 붙인다.
     * 어느 것부터 고치느냐에 따라 끌기 수가 달라질 수 있어(K2, K3 을 K4 앞에 붙이려면 K3 먼저) 모든 깨진 묶음을 본다.
     */
    private fun repair() = eachGroup { r, row, g ->
        if (!row.ok[g]) {
            if (played < quota) for (x in left.indices) if (left[x] > 0) attachHand(x, r, row, g)
            val spare = level - extra; val n = row.size(g); val a = row.from[g]
            if (spare >= tileMs) {
                val fitL = row.fit(g, false); val fitR = row.fit(g, true)
                eachGroup { r2, row2, g2 ->
                    if (r2 != r || g2 != g) {
                        val a2 = row2.from[g2]; val n2 = row2.size(g2)
                        for (c in a2 until a2 + n2) {
                            if (has(fitR, row2.s[c])) fromBoard(r2, c, 1, r, a + n - 1, true)
                            if (has(fitL, row2.s[c])) fromBoard(r2, c, 1, r, a, false)
                        }
                        if (n2 > 1 && spare >= groupMs) {
                            if (has(fitR, row2.s[a2])) fromBoard(r2, a2, n2, r, a + n - 1, true)
                            if (has(fitL, row2.s[a2 + n2 - 1])) fromBoard(r2, a2, n2, r, a, false)
                        }
                    }
                }
                // 다른 깨진 묶음에 붙이는 것은 그 묶음 차례에 데려오므로, 여기서는 멀쩡한 묶음에만 붙여 본다
                for (c in a until a + n) attachBoard(r, c, 1, except = g, onlyOk = true)
                if (n > 1 && spare >= groupMs) attachBoard(r, a, n, except = g, onlyOk = true)
                // 규칙에 맞을 수 없는 묶음(잘못 놓은 타일이 낀 것)은 한 장을 따로 빼거나 반대쪽 끝으로 옮긴다
                if (!row.can[g]) for (c in a until a + n) {
                    if (newRows) fromBoard(r, c, 1, -1, 0, true)
                    if (c > a && c == a + n - 1) fromBoard(r, c, 1, r, a, false)
                    if (c == a) fromBoard(r, c, 1, r, a + n - 1, true)
                }
            }
        }
    }

    private inline fun eachGroup(f: (Int, Row, Int) -> Unit) {
        for (r in 0 until rows.size) { val row = rows[r] ?: continue; for (g in row.from.indices) f(r, row, g) }
    }

    private fun has(mask: Long, c: Char) = mask ushr (c.code - 1) and 1L == 1L

    private fun attachHand(x: Int, r: Int, row: Row, g: Int) {
        if (has(row.fit(g, true), code(x))) fromHand(x, r, row.to[g] - 1, true)
        if (has(row.fit(g, false), code(x))) fromHand(x, r, row.from[g], false)
    }

    /** r 줄 c 칸부터 n 장을, 붙을 수 있는 다른 모든 묶음에 붙여 본다. */
    private fun attachBoard(r: Int, c: Int, n: Int, except: Int, onlyOk: Boolean = false) {
        val s = rows[r]!!.s
        eachGroup { r2, row2, g2 ->
            if ((r2 != r || g2 != except) && (!onlyOk || row2.ok[g2])) {
                if (has(row2.fit(g2, true), s[c])) fromBoard(r, c, n, r2, row2.to[g2] - 1, true)
                if (has(row2.fit(g2, false), s[c + n - 1])) fromBoard(r, c, n, r2, row2.from[g2], false)
            }
        }
    }

    private fun fromHand(x: Int, to: Int, cell: Int, right: Boolean) {
        val old = if (to < 0) null else rows[to]
        val new = (if (old == null) row(code(x).toString(), FREE, FREE) else put(old, cell, right, code(x).toString())) ?: return
        val i = if (to < 0) rows.size.also { rows += null } else to
        left[x]--; handLeft--; played++; hash -= handHash(x)
        set(i, new); path += Step(-1, x, 1, to, cell, right)
        search()
        path.removeAt(path.size - 1); set(i, old)
        if (to < 0) rows.removeAt(i)
        left[x]++; handLeft++; played--; hash += handHash(x)
    }

    private fun fromBoard(r: Int, c: Int, n: Int, to: Int, cell: Int, right: Boolean) {
        val src = rows[r]!!; val piece = src.s.substring(c, c + n)
        val rest = take(src, c, n)
        // 같은 줄 안에서 옮기면, 앞쪽이 비어 줄이 짧아진 만큼 칸 번호가 당겨진다
        val at = if (to == r && c == 0) cell - lead(src.s, n) else cell
        val old = if (to < 0) null else if (to == r) rest else rows[to]
        val new = (if (to < 0) row(piece, FREE, FREE) else put(old ?: return, at, right, piece)) ?: return
        val i = if (to < 0) rows.size.also { rows += null } else to
        val cost = if (n > 1) groupMs else tileMs
        val dst = rows[i]
        val before = hash
        extra += cost
        set(r, rest); set(i, new); path += Step(r, c, n, to, at, right)
        if (hash != before) search() // 판 구성이 그대로인 이동은 뜻이 없다
        path.removeAt(path.size - 1); set(i, dst); set(r, src)
        if (to < 0) rows.removeAt(i)
        extra -= cost
    }

    private fun lead(s: String, n: Int): Int { var k = n; while (k < s.length && s[k] == GAP) k++; return k }

    private fun points(): Int { var p = 0; eachGroup { _, row, g -> p += points(row.s.substring(row.from[g], row.to[g])) }; return p }

    // ------------------------------------------------------------ 찾은 순서를 실제 타일 번호로

    /** 타일 번호로 된 판. 줄마다 칸 → 번호(-1 = 빈칸). */
    private inner class Table {
        val rows = ArrayList<IntArray>()
        init { var id = 0; for (b in board) rows += IntArray(b.size) { if (b[it] == null) -1 else id++ } }
        fun trim(r: IntArray): IntArray {
            val a = r.indexOfFirst { it >= 0 }
            return if (a < 0) IntArray(0) else r.copyOfRange(a, r.indexOfLast { it >= 0 } + 1)
        }
        fun lift(tiles: List<Int>) { for (i in rows.indices) if (rows[i].any { it in tiles }) rows[i] = trim(IntArray(rows[i].size) { k -> if (rows[i][k] in tiles) -1 else rows[i][k] }) }
        /** 놓을 칸이 비어 있지 않으면 false */
        fun drop(tiles: List<Int>, anchor: Int?, right: Boolean): Boolean {
            if (anchor == null) { rows += tiles.toIntArray(); return true }
            val i = rows.indexOfFirst { anchor in it }; if (i < 0) return false
            val at = rows[i].indexOf(anchor) + if (right) 1 else -tiles.size
            val pad = maxOf(0, -at); val old = rows[i]
            val new = IntArray(maxOf(old.size + pad, at + pad + tiles.size)) { k -> old.getOrElse(k - pad) { -1 } }
            for (k in tiles.indices) { if (new[at + pad + k] >= 0) return false; new[at + pad + k] = tiles[k] }
            rows[i] = new
            return true
        }
        fun groups(): List<List<Int>> {
            val out = ArrayList<ArrayList<Int>>()
            for (r in rows) for (k in r.indices) if (r[k] >= 0) { if (k == 0 || r[k - 1] < 0) out += ArrayList<Int>(); out.last() += r[k] }
            return out
        }
    }

    private class Raw(val tiles: List<Int>, val anchor: Int?, val right: Boolean)

    private fun build(steps: List<Step>): Plan {
        val t = Table(); val free = (boardSize until kinds.size).toMutableList()
        val raw = steps.map { s ->
            val tiles = if (s.row < 0) listOf(free.first { index(kinds[it]) == s.cell }.also { free.remove(it) })
                else t.rows[s.row].slice(s.cell until s.cell + s.n)
            t.lift(tiles)
            val anchor = if (s.to < 0) null else t.rows[s.to][s.toCell]
            check(t.drop(tiles, anchor, s.right))
            Raw(tiles, anchor, s.right)
        }
        // 멈출 수 있는 지점까지를 한 덩어리로 보고, 서로 상관없는 덩어리는 시간당 손패가 많은 것부터, 같으면 짧은 것부터.
        // 생각보다 느려도 그때까지 가장 많이 낸 상태에서 멈출 수 있다.
        var order = ArrayList<List<Raw>>()
        var cur = ArrayList<Raw>()
        for ((r, d) in raw.zip(replay(raw)!!)) { cur += r; if (d.safe) { order += cur; cur = ArrayList() } }
        if (cur.isNotEmpty()) order += cur
        fun better(a: List<Raw>, b: List<Raw>): Boolean {
            fun hand(l: List<Raw>) = l.count { it.tiles[0] >= boardSize }
            fun ms(l: List<Raw>) = l.sumOf { cost(it) }
            val x = hand(a) * ms(b); val y = hand(b) * ms(a)
            return x > y || x == y && ms(a) < ms(b)
        }
        repeat(order.size) {
            for (i in 0 until order.size - 1) if (better(order[i + 1], order[i])) {
                val swapped = ArrayList(order).also { it[i] = order[i + 1]; it[i + 1] = order[i] }
                val re = replay(swapped.flatten())
                // 덩어리마다 끝이 여전히 멈출 수 있는 지점이어야 한다
                if (re != null && swapped.runningFold(0) { n, l -> n + l.size }.drop(1).all { re[it - 1].safe }) order = swapped
            }
        }
        val out = order.flatten()
        return Plan(replay(out)!!, bestPlayed, out.sumOf { cost(it) }, !timedOut, already && safe(Table().groups()))
    }

    private fun cost(r: Raw) = if (r.tiles.size > 1) groupMs else tileMs

    /** 순서대로 해 본 결과. 할 수 없는 순서면 null. */
    private fun replay(raw: List<Raw>): List<Drag>? {
        val t = Table(); var n = 0
        return raw.map { r ->
            if (r.tiles.size > 1 && t.groups().none { it == r.tiles }) return null
            t.lift(r.tiles)
            if (!t.drop(r.tiles, r.anchor, r.right)) return null
            if (r.tiles[0] >= boardSize) n++
            val g = t.groups()
            if (r.anchor != null && !text(g.first { r.tiles[0] in it }).let { possible(it, 0, it.length) }) return null
            Drag(r.tiles, r.anchor, r.right, (n > 0 || already) && safe(g), g)
        }
    }

    private fun text(g: List<Int>) = String(CharArray(g.size) { code(index(kinds[g[it]])) })
    private fun safe(groups: List<List<Int>>) = groups.map(::text).let { s ->
        s.all { it.length >= 3 && possible(it, 0, it.length) } && (minPoints == 0 || s.sumOf { points(it) } >= minPoints)
    }

    companion object {
        /** 한 장 끌기: 실제 화면에서 2.7~3.5초. 묶음 끌기는 재지 못해 꾹 누르는 시간을 더한 추정값. */
        const val TILE_MS = 3000
        const val GROUP_MS = 4000
        /** 묶음 끌기를 쓰지 않을 때의 groupMs */
        const val NEVER = Int.MAX_VALUE
        /** 이 칸 수 이상 비어 있으면 자리를 따지지 않는다 */
        const val FREE = 13

        /**
         * 한 턴의 계획. 손패 조커는 이번 턴에 손패를 모두 털 수 있을 때만 쓰고, 아니면 없는 셈 친다.
         * 첫 등록 전([meldDone]=false)이면 board 는 이번 턴에 내가 놓은 묶음만 준다.
         */
        fun forTurn(
            board: List<List<TileKind?>>, hand: List<TileKind>, room: List<Pair<Int, Int>>, ms: Int, meldDone: Boolean, already: Boolean,
            tileMs: Int = TILE_MS, groupMs: Int = GROUP_MS, millis: Long = 700, newRows: Boolean = true,
        ): Plan? {
            val points = if (meldDone) 0 else 30
            if (hand.any { it.isJoker } && hand.size * tileMs <= ms)
                Planner(board, hand, room, tileMs, groupMs, newRows).solve(ms, points, already, atLeast = hand.size, millis = millis)?.let { return it }
            // 조커가 빠져도 타일 번호가 밀리지 않게 손패를 그대로 두고 쓰지 못하게만 한다
            val p = Planner(board, hand, room, tileMs, groupMs, newRows)
            p.solve(ms, points, already, millis = millis, useJoker = false)?.let { return it }
            // 다 살펴보지 못해서 못 찾은 것이면, 시간이 넉넉할 때 한 번 더 오래 찾아보고 포기한다
            if (!p.timedOut || ms < 15000) return null
            return Planner(board, hand, room, tileMs, groupMs, newRows).solve(ms, points, already, millis = millis * 3, useJoker = false)
        }

        private const val JOKER = 52
        private const val GAP = '\u0000'
        private val GAPS = GAP.toString().repeat(16)
        // 이미 본 판(해시 → 회차와 그때 쓴 시간). 2MB 라 매번 새로 잡지 않고 함께 쓴다. 계산은 한 스레드에서만 한다.
        private const val TABLE = 1 shl 17
        private val seenKey by lazy { LongArray(TABLE) }
        private val seenVal by lazy { LongArray(TABLE) }
        private var pass = 0

        private fun index(k: TileKind) = if (k.isJoker) JOKER else k.color!!.ordinal * 13 + k.value - 1
        private fun code(index: Int) = (index + 1).toChar()
        private fun handHash(k: Int): Long { val h = (k + 1) * -0x61c8864680b583ebL; return (h xor (h ushr 31)) * -0x4b47d0c5a3a4c36dL }

        /** 세 장 이상으로 늘리면 규칙에 맞는 세트가 될 수 있는 묶음인지. before/after 는 양 끝에 더해 볼 타일. */
        private fun possible(s: String, from: Int, to: Int, before: Char = GAP, after: Char = GAP): Boolean {
            val a = if (before != GAP) from - 1 else from; val b = if (after != GAP) to + 1 else to
            val n = b - a
            var color = -1; var value = 0; var first = 0; var run = true; var group = n <= 4; var colors = 0
            for (i in 0 until n) {
                val c = if (i == 0 && before != GAP) before else if (i == n - 1 && after != GAP) after else s[a + i]
                val k = c.code - 1
                if (k == JOKER) continue
                val kc = k / 13; val kv = k % 13 + 1
                if (color < 0) { color = kc; value = kv; first = i; if (kv - i < 1 || kv - i + n - 1 > 13) run = false }
                else {
                    if (kc != color || kv - value != i - first) run = false
                    if (kv != value) group = false
                }
                if (colors and (1 shl kc) != 0) group = false
                colors = colors or (1 shl kc)
                if (!run && !group) return false
            }
            return true
        }

        private fun points(g: String): Int {
            val real = g.indices.filter { g[it].code - 1 != JOKER }
            if (real.isEmpty()) return 0
            val v = (g[real[0]].code - 1) % 13 + 1
            // 실제 타일이 한 장뿐이면 두 가지로 읽히므로 낮은 쪽으로 센다
            val asGroup = v * g.length; val asRun = g.indices.sumOf { v - real[0] + it }
            return if (real.size == 1) minOf(asGroup, asRun) else if (real.all { (g[it].code - 1) % 13 + 1 == v }) asGroup else asRun
        }
    }
}
