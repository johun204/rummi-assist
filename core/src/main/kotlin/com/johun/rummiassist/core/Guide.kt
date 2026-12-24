package com.johun.rummiassist.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 화면을 한 장씩 받아 "지금 할 것"과 "다음 것"을 알려 준다.
 *
 * 계획은 내 차례 동안 고정하고, 진행은 좌표가 아니라 판의 묶음 구성으로 확인한다(게임이 축척을 바꿔도 그대로).
 * 계획에 없는 구성이 되었거나 타일 구성이 바뀌었을 때만 지금 판에서 다시 계산한다.
 * 놓을 자리는 "어느 타일의 옆"으로 기억하고, 그 타일의 지금 위치에서 매번 구한다.
 */
class Guide(private val millis: Long = 1000) {
    /** 옮길 타일들의 지금 자리와 놓을 자리. to 가 비었으면 가리킬 빈 곳이 없음(게임이 자리를 만들어 줌) */
    class Arrow(val from: List<Rect>, val to: List<Rect>, val text: String)
    class View(val text: String, val seconds: Int? = null, val canStop: Boolean = false, val now: Arrow? = null, val next: Arrow? = null)

    val clock = TurnClock()
    var meldDone = true; set(v) { field = v; dirty = true }
    /** 첫 등록이 끝난 것을 알아채 [meldDone] 을 스스로 바꿨을 때 */
    var onMeldDone: () -> Unit = {}
    /** 자동으로 내기. 켜면 묶음 끌기 없이 한 장씩만 옮기는 계획을 세운다. */
    var auto = false; set(v) { field = v; dirty = true; pause = null; tries.clear() }
    /** 이번 턴 동안 자동 조작을 멈춘 까닭 */
    var pause: String? = null; private set
    val autoOn get() = auto && pause == null

    private var view = View("분석 중…")
    private var lastSig = ""
    private var stable = false
    private var dirty = false
    private val tries = HashMap<String, Int>()

    /** 내 차례 첫 화면의 판(이번 턴에 낸 타일을 알려고)과 손패 장수 */
    private var startBoard: List<List<TileKind>>? = null
    private var startHand = 0

    // ---- 고정된 계획. 타일 번호 → 종류, 단계마다의 판 구성, 지금 몇 번째까지 했는지
    private var kinds = emptyList<TileKind>()
    private var drags = emptyList<Planner.Drag>()
    private var none = true
    private var safeNow = false
    private var states = emptyList<List<List<Int>>>()
    private var total = emptyMap<TileKind, Int>()
    private var pos = 0
    private var where = HashMap<Int, Rect>()

    fun pauseAuto(why: String) { if (autoOn) pause = why }

    /** 자동으로 옮길 다음 이동. 같은 판에서 같은 이동이 두 번 안 되면 멈춘다. */
    fun takeAuto(): Arrow? {
        val a = view.now ?: return null
        if (!autoOn || !stable || !clock.mine) return null
        if (a.to.isEmpty()) { pauseAuto("빈 곳을 못 찾음"); return null }
        val key = compOf(states[pos]).toString() + a.text
        if (tries.merge(key, 1, Int::plus)!! > 2) { pauseAuto("같은 이동이 두 번 안 됨"); return null }
        stable = false; lastSig = "" // 옮긴 뒤의 화면을 새로 두 번 확인할 때까지 다음 이동을 주지 않는다
        return a
    }

    fun frame(rec: Recognizer.Result, ring: Boolean, digits: Int?, now: Long): View {
        if (clock.update(ring, digits, now)) {
            startBoard = null; none = true; states = emptyList(); pause = null; tries.clear()
            view = View("분석 중…")
        }
        val sig = rec.tiles.map { "${it.kind}${if (it.inHand) 'h' else 'b'}${it.glyph.cx / 8},${it.glyph.cy / 8}" }.sorted().joinToString()
        stable = sig == lastSig && rec.tiles.isNotEmpty(); lastSig = sig
        if (!clock.mine) {
            // 첫 등록은 세 장 이상 내고 턴이 넘어갔으면 끝난 것
            if (stable) startBoard?.let { b ->
                if (!meldDone && startHand - rec.hand.size >= 3 && rec.board.size - b.sumOf { it.size } >= 3) { meldDone = true; onMeldDone() }
                startBoard = null
            }
            view = View("상대 차례")
        } else if (stable) view = step(rec, now) // 끄는 중(화면이 변하는 중)에는 하던 안내를 그대로 둔다
        return View(view.text, if (clock.mine) clock.left(now).toInt() else null, view.canStop, view.now, view.next)
    }

    private fun kindsOf(groups: List<List<DetectedTile>>) = groups.map { g -> g.map { it.kind } }
    private fun comp(groups: List<List<TileKind>>) = groups.map { it.joinToString(" ") }.sorted()
    private fun compOf(ids: List<List<Int>>) = comp(ids.map { g -> g.map { kinds[it] } })
    private fun valid(groups: List<List<DetectedTile>>) = groups.all { g -> Solver.isValidSet(g.map { it.kind }) }

    /** 내가 움직여도 되는 묶음: 첫 등록 전에는 이번 턴에 내가 놓은 것만 */
    private fun mine(rec: Recognizer.Result): List<List<DetectedTile>> {
        if (meldDone) return rec.boardSets
        val old = startBoard!!.toMutableList()
        return rec.boardSets.filter { g -> !old.remove(g.map { it.kind }) }
    }

    private fun step(rec: Recognizer.Result, now: Long): View {
        if (startBoard == null) { startBoard = kindsOf(rec.boardSets); startHand = rec.hand.size }
        val own = mine(rec)
        val old = startBoard!!.flatten().toMutableList()
        val already = rec.board.count { !old.remove(it.kind) } > 0
        val count = rec.tiles.groupingBy { it.kind }.eachCount()
        val c = comp(kindsOf(own))
        val at = states.indices.sortedBy { abs(it - pos) }.firstOrNull { compOf(states[it]) == c } ?: -1
        if (dirty || at < 0 || count != total) { dirty = false; replan(rec, own, already, count, now) } else pos = at
        // 계획을 다 했는데 시간이 남았으면 더 낼 수 있는지 한 번 더 본다
        if (pos == drags.size && pos > 0) replan(rec, own, already, count, now)
        return show(rec, own, already, now) ?: run {
            // 놓을 자리가 다른 세트에 막힘(옆 세트가 늘어난 경우): 지금 빈칸으로 다시 계산
            replan(rec, own, already, count, now)
            show(rec, own, already, now)
        } ?: View("빈 곳에 놓을 자리를 못 찾았어요")
    }

    private fun margin() = if (autoOn) 4.0 else 1.5
    private fun cost(d: Planner.Drag) = if (d.tiles.size > 1) Planner.GROUP_MS else if (autoOn) AUTO_TILE_MS else Planner.TILE_MS

    private fun replan(rec: Recognizer.Result, own: List<List<DetectedTile>>, already: Boolean, count: Map<TileKind, Int>, now: Long) {
        val rows = Grid(rec).rows(own)
        val tiles = rows.flatMap { it.tiles.filterNotNull() } + rec.hand
        kinds = tiles.map { it.kind }; total = count; pos = 0
        where = HashMap(); tiles.forEachIndexed { i, t -> where[i] = t.rect }
        val plan = Planner.forTurn(
            rows.map { r -> r.tiles.map { it?.kind } }, rec.hand.map { it.kind }, rows.map { it.left to it.right }, ((clock.left(now) - margin()) * 1000).toInt().coerceAtLeast(0),
            meldDone, already, if (autoOn) AUTO_TILE_MS else Planner.TILE_MS, if (autoOn) Planner.NEVER else Planner.GROUP_MS, millis,
        )
        none = plan == null; safeNow = plan?.safeNow == true
        drags = plan?.drags ?: emptyList()
        states = listOf(own.map { g -> g.map { t -> tiles.indexOfFirst { it === t } } }) + drags.map { it.after }
    }

    private fun show(rec: Recognizer.Result, own: List<List<DetectedTile>>, already: Boolean, now: Long): View? {
        val todo = drags.drop(pos)
        val safe = if (pos > 0) drags[pos - 1].safe else safeNow
        if (none) return View("뽑으세요")
        if (todo.isEmpty()) return View("다 냈어요 — ✓를 누르세요", canStop = true)
        // 멈출 수 있는 지점에서는, 다음에 멈출 수 있는 지점까지 시간이 될 때만 이어서 안내한다
        val until = todo.subList(0, todo.indexOfFirst { it.safe } + 1).sumOf { cost(it) } / 1000.0
        if ((safe || !already) && valid(rec.boardSets) && until > clock.left(now) - margin() + 0.5)
            return if (already) View("시간이 없어요 — ✓를 누르세요", canStop = true) else View("뽑으세요")
        locate(rec, own)
        val grid = Grid(rec)
        val at = HashMap(where)
        val a = arrow(0, at, grid, rec) ?: return null
        todo[0].tiles.forEachIndexed { i, t -> a.to.getOrNull(i)?.let { at[t] = it } }
        val b = if (todo.size > 1 && a.to.isNotEmpty()) arrow(1, at, grid, rec) else null
        return View(a.text + if (safe) " · 여기서 멈춰도 됨" else "", canStop = safe, now = a, next = b)
    }

    /** 계획의 타일 번호마다 지금 화면의 위치. 똑같은 묶음이 여럿이면 직전 위치에서 가까운 것. */
    private fun locate(rec: Recognizer.Result, own: List<List<DetectedTile>>) {
        fun far(id: Int, r: Rect) = where[id]?.let { hypot((it.cx - r.cx).toDouble(), (it.cy - r.cy).toDouble()) } ?: 0.0
        val new = HashMap<Int, Rect>()
        val groups = own.toMutableList(); val hand = rec.hand.toMutableList()
        for (g in states[pos]) {
            val hit = groups.filter { d -> d.map { it.kind } == g.map { kinds[it] } }.minBy { far(g[0], it[0].rect) }
            groups.remove(hit); g.forEachIndexed { i, t -> new[t] = hit[i].rect }
        }
        for (t in kinds.indices) if (t !in new) hand.filter { it.kind == kinds[t] }.minByOrNull { far(t, it.rect) }?.let { hand.remove(it); new[t] = it.rect }
        where = new
    }

    /** 남은 k 번째 이동의 화살표. 놓을 칸에 다른 타일이 있으면 null. */
    private fun arrow(k: Int, at: Map<Int, Rect>, grid: Grid, rec: Recognizer.Result): Arrow? {
        val i = pos + k; val d = drags[i]
        val from = d.tiles.map { at[it] ?: return null }
        val onBoard = states[i].flatten().toSet()
        val others = onBoard.filter { it !in d.tiles }.mapNotNull { at[it] } +
            (if (meldDone) emptyList() else mine(rec).flatten().toSet().let { m -> rec.board.filter { it !in m }.map { it.rect } })
        val to = if (d.anchor != null) {
            val a = at[d.anchor] ?: return null
            d.tiles.indices.map { n -> grid.cell(a.cx + (if (d.right) n + 1 else n - d.tiles.size) * grid.pitch, a.cy) }
        } else {
            // 이 자리에서 완성될 세트가 들어갈 만큼 넓은 곳
            val set = drags.drop(i).first { it.safe }.after.first { d.tiles[0] in it }
            val n = set.indexOf(d.tiles[0])
            grid.empty(others, n, set.size - 1 - n, from[0])?.let { listOf(it) } ?: emptyList()
        }
        if (to.any { t -> others.any { grid.overlaps(t, it) } }) return null
        fun name(t: Int) = kinds[t].let { if (it.isJoker) "조커" else "${it.color!!.label} ${it.value}" }
        val what = if (d.tiles.size > 1) "${name(d.tiles[0])}부터 ${d.tiles.size}장 꾹 눌러 한 번에" else name(d.tiles[0])
        return Arrow(from, to, what + " → " + if (d.anchor == null) "빈 곳" else name(d.anchor) + if (d.right) " 오른쪽" else " 왼쪽")
    }

    companion object {
        /** 자동 조작으로 한 장 옮기고 결과를 확인하는 데 드는 시간(추정: 끌기 0.8초 + 화면 두 번 확인). */
        const val AUTO_TILE_MS = 2500
    }
}

/** 지금 화면의 판을 칸 단위로 본 것. */
class Grid(private val rec: Recognizer.Result) {
    private val w: Int
    private val h: Int
    val pitch: Double
    init {
        val board = rec.board
        val ref = (board.firstOrNull() ?: rec.tiles.first()).rect
        val scale = if (board.isEmpty()) 0.94 else 1.0
        w = (ref.width * scale).roundToInt(); h = (w * 1.48).roundToInt()
        val steps = rec.boardSets.flatMap { s -> s.zipWithNext { a, b -> b.rect.cx - a.rect.cx } }.sorted()
        pitch = if (steps.isEmpty()) w * 1.045 else steps[steps.size / 2].toDouble()
    }

    fun cell(cx: Double, cy: Int) = Rect((cx - w / 2.0).roundToInt(), cy - h / 2, (cx - w / 2.0).roundToInt() + w, cy - h / 2 + h)
    fun overlaps(a: Rect, b: Rect) = abs(a.cx - b.cx) < pitch * 0.75 && abs(a.cy - b.cy) < h * 0.75

    /** 이어질 수 있는 이웃끼리 묶은 한 줄(null = 빈칸)과, 옆 세트까지 비어 있는 칸 수(판 끝은 게임이 늘려 주므로 제한 없음) */
    class Row(val tiles: List<DetectedTile?>, val left: Int, val right: Int)

    fun rows(groups: List<List<DetectedTile>>): List<Row> {
        fun line(t: DetectedTile) = rec.board.filter { abs(it.rect.cy - t.rect.cy) < h * 0.75 }
        fun cells(d: Int?) = if (d == null) Planner.FREE else floor(d / pitch - 0.75).toInt().coerceIn(0, Planner.FREE)
        fun right(g: List<DetectedTile>) = line(g.last()).filter { it.rect.cx > g.last().rect.cx }.minByOrNull { it.rect.cx }
        fun left(g: List<DetectedTile>) = line(g[0]).filter { it.rect.cx < g[0].rect.cx }.maxByOrNull { it.rect.cx }
        val rest = groups.sortedBy { it[0].rect.cx }.toMutableList()
        val out = ArrayList<Row>()
        while (rest.isNotEmpty()) {
            val first = rest.removeAt(0); var last = first; val row = ArrayList<DetectedTile?>(first)
            while (true) {
                // 1 2 3 _ 5 6 7 의 빈칸에 4 를 놓으면 한 세트로 이어진다
                val n = rest.firstOrNull { right(last) in it } ?: break
                if (cells(n[0].rect.cx - last.last().rect.cx) != 1 || ALL.none { x -> Solver.isValidSet(last.map { it.kind } + x + n.map { it.kind }) }) break
                rest.remove(n); row += null; row += n; last = n
            }
            out += Row(row, cells(left(first)?.let { first[0].rect.cx - it.rect.cx }), cells(right(last)?.let { it.rect.cx - last.last().rect.cx }))
        }
        return out
    }

    /** 왼쪽 l 칸, 오른쪽 r 칸이 더 비어 있는 빈 칸. 그만큼 넓은 곳이 없으면 가장 넓은 곳, 빈 칸이 아예 없으면 null. */
    fun empty(tiles: List<Rect>, l: Int, r: Int, near: Rect): Rect? {
        val x0 = minOf(rec.width * 0.165, tiles.minOfOrNull { it.left }?.toDouble() ?: 1e9) + w / 2.0
        val x1 = maxOf(rec.width * 0.85, tiles.maxOfOrNull { it.right }?.toDouble() ?: 0.0) - w / 2.0
        val y0 = (minOf(rec.height * 0.10, tiles.minOfOrNull { it.top }?.toDouble() ?: 1e9) + h / 2.0).toInt()
        val y1 = (rec.rackTop - h * 0.55).toInt()
        val lines = tiles.map { it.cy }.distinct()
        val ys = (lines.flatMap { y -> (-8..8).map { y + (it * h * 1.04).roundToInt() } } + (y0..maxOf(y0, y1) step maxOf(1, h / 4))).filter { it in y0..y1 }.distinct()
        // 다른 줄과 어중간하게 어긋나면 어느 줄에 놓은 것인지 애매하다. 나란하거나 한 줄 넘게 떨어진 높이를 먼저 쓴다.
        val (clean, rough) = ys.partition { y -> lines.all { abs(it - y) < h * 0.1 || abs(it - y) > h * 0.95 } }
        return spot(clean, tiles, l, r, near, x0, x1) ?: spot(rough, tiles, l, r, near, x0, x1)
    }

    private fun spot(ys: List<Int>, tiles: List<Rect>, l: Int, r: Int, near: Rect, x0: Double, x1: Double): Rect? {
        var best: Rect? = null; var score = -1e9
        for (y in ys) {
            val row = tiles.filter { abs(it.cy - y) < h * 0.95 }
            var x = x0
            while (x <= x1 + pitch * 0.1) {
                // 옆 세트와 한 칸은 띄워야 다른 세트로 남는다
                val a = minOf((x - (row.filter { it.cx <= x }.maxOfOrNull { it.cx } ?: -99999)) / pitch - 2, (x - x0) / pitch)
                val b = minOf(((row.filter { it.cx > x }.minOfOrNull { it.cx } ?: 99999) - x) / pitch - 2, (x1 - x) / pitch)
                if (a > -0.1 && b > -0.1) {
                    val s = minOf(a, l.toDouble()) + minOf(b, r.toDouble()) - hypot(x - near.cx, (y - near.cy).toDouble()) / rec.width * 0.2
                    if (s > score) { score = s; best = cell(x, y) }
                }
                x += pitch / 2
            }
        }
        return best
    }

    private companion object { val ALL = TileColor.entries.flatMap { c -> (1..13).map { TileKind.of(c, it) } } }
}
