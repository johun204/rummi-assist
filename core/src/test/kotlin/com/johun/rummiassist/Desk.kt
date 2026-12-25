package com.johun.rummiassist

import com.johun.rummiassist.core.*
import org.junit.Assert.assertFalse
import kotlin.math.abs
import kotlin.math.roundToInt

/** 화면 좌표로 된 가짜 게임판. 화살표대로 타일을 옮기고, 그때의 인식 결과를 만들어 준다. */
class Desk(board: List<DetectedTile>, hand: List<DetectedTile>, private val rackTop: Int, private val w: Int, private val h: Int, private val pitch: Double) {
    constructor(r: Recognizer.Result, pitch: Double) : this(r.board, r.hand, r.rackTop, r.width, r.height, pitch)
    val board = board.toMutableList()
    val hand = hand.toMutableList()
    var scale = 1.0; private set

    fun groups(): List<List<DetectedTile>> {
        val rows = ArrayList<MutableList<DetectedTile>>()
        for (t in board.sortedBy { it.rect.cy }) (rows.firstOrNull { abs(it[0].rect.cy - t.rect.cy) < t.rect.height / 3 } ?: ArrayList<DetectedTile>().also { rows += it }) += t
        return rows.flatMap { r ->
            val out = ArrayList<MutableList<DetectedTile>>()
            for (t in r.sortedBy { it.rect.cx }) if (out.isNotEmpty() && t.rect.cx - out.last().last().rect.cx < pitch * scale * 1.4) out.last() += t else out += mutableListOf(t)
            out
        }
    }
    fun valid() = groups().all { g -> Solver.isValidSet(g.map { it.kind }) }
    fun result() = groups().let { Recognizer.Result(it.flatten() + hand, it, rackTop, w, h) }

    /** 화살표대로 옮긴다. 다른 타일 위에 놓으면 실패. 붙인 곳 건너편의 다른 세트(빈 곳에 놓았으면 양쪽)와 닿으면 게임처럼 그쪽을 한 칸 민다. */
    fun follow(a: Guide.Arrow) {
        val moved = a.from.map { r -> (board + hand).minBy { abs(it.rect.cx - r.cx) + abs(it.rect.cy - r.cy) } }
        if (moved.size > 1) assert(groups().any { it == moved }) { "묶음 전체가 아님" }
        // 판 아래 받침대까지의 틈은 판이 아니다. 거기 놓으면 손패로 돌아온다.
        val bottom = maxOf((h * 0.68).toInt(), board.maxOfOrNull { it.rect.bottom } ?: 0)
        for (r in a.to) check(r.bottom <= bottom + 2) { "${a.text}: 판 아래 틈에 놓음 ${r.bottom} > $bottom" }
        val before = groups()
        board.removeAll(moved); hand.removeAll(moved)
        val ref = board.firstOrNull()?.rect
        val put = moved.zip(a.to).map { (t, r) ->
            for (o in board) assertFalse("${a.text}: 놓을 칸에 ${o.kind} 이 있음", abs(o.rect.cx - r.cx) < r.width * 0.7 && abs(o.rect.cy - r.cy) < r.height * 0.7)
            val fit = ref?.let { Rect(r.cx - it.width / 2, r.cy - it.height / 2, r.cx - it.width / 2 + it.width, r.cy - it.height / 2 + it.height) } ?: r
            DetectedTile(t.kind, fit, fit, false, 0.0)
        }
        board += put
        val g = groups().first { put[0] in it }
        if (!canGrow(g.map { it.kind })) for (dir in intArrayOf(-1, 1)) {
            // 놓은 타일의 그쪽 옆이 원래 다른 세트였으면(두 칸 차이) 밀어낸다
            val edge = if (dir < 0) put.first() else put.last()
            val far = g.filter { (it.rect.cx - edge.rect.cx) * dir > 0 }
            val other = before.filter { b -> far.any { it in b } && b.none { m -> m in g && m !in far } }.flatten().filter { it in far }
            if (far.isEmpty() || other.size != far.size || !a.text.contains("빈 곳") && !a.text.contains(if (dir > 0) "오른쪽" else "왼쪽")) continue
            val line = board.filter { abs(it.rect.cy - edge.rect.cy) < edge.rect.height / 2 && (it.rect.cx - edge.rect.cx) * dir > 0 }
            board.removeAll(line)
            board += line.map { it.copy(rect = it.rect.move(dir * pitch * scale, 0.0), glyph = it.glyph.move(dir * pitch * scale, 0.0)) }
        }
        // 판이 옆으로 넘치면 게임처럼 축척을 줄여 다 들어오게 한다
        val x0 = board.minOf { it.rect.left }; val x1 = board.maxOf { it.rect.right }; val a0 = w * 0.16; val a1 = w * 0.86
        if (x0 < a0 - 4 || x1 > a1 + 4) { val s = minOf(1.0, (a1 - a0) / (x1 - x0)); val y = board.minOf { it.rect.top }; rescale(s, (if (x0 < a0) a0 else a1 - (x1 - x0) * s) - x0 * s, y - y * s) }
    }

    /** 조커로 채우면 규칙에 맞는 묶음인지(만드는 중인 세트) */
    private fun canGrow(g: List<TileKind>) = (0..2).any { a -> (0..2).any { b -> Solver.isValidSet(List(a) { TileKind.JOKER } + g + List(b) { TileKind.JOKER }) } }

    /** 게임이 판의 축척과 위치를 바꾼 것처럼 */
    fun rescale(s: Double, tx: Double, ty: Double) {
        scale *= s
        fun f(r: Rect): Rect { val x = r.cx * s + tx; val y = r.cy * s + ty; return Rect((x - r.width * s / 2).roundToInt(), (y - r.height * s / 2).roundToInt(), (x + r.width * s / 2).roundToInt(), (y + r.height * s / 2).roundToInt()) }
        val new = board.map { it.copy(rect = f(it.rect), glyph = f(it.glyph)) }
        board.clear(); board += new
    }
    private fun Rect.move(dx: Double, dy: Double) = Rect(left + dx.roundToInt(), top + dy.roundToInt(), right + dx.roundToInt(), bottom + dy.roundToInt())
}

/** 내 차례 하나를 안내대로 끝까지 한다. 멈춰도 된다고 한 순간마다 판을 검사하고, 옮긴 화살표를 돌려준다. */
class Turn(val guide: Guide, val desk: Desk, var now: Long = 100_000, private val dragMs: Long = 3000) {
    val moves = ArrayList<Guide.Arrow>()
    lateinit var view: Guide.View
    init { repeat(2) { guide.frame(desk.result(), false, null, now); now += 400 } } // 상대 차례
    fun look(): Guide.View {
        repeat(2) { now += 50; view = guide.frame(desk.result(), true, null, now) }
        if (view.canStop) check(desk.valid()) { "멈춰도 된다는데 무효: ${desk.groups().map { g -> g.map { it.kind } }}" }
        return view
    }
    fun play(change: (Int) -> Unit = {}): Turn {
        look()
        while (true) {
            val a = view.now?.takeIf { it.to.isNotEmpty() } ?: break
            check(moves.size < 40) { "끝나지 않음: ${moves.takeLast(4).map { it.text }}" }
            val next = view.next?.text
            desk.follow(a); moves += a; now += dragMs - 100
            change(moves.size)
            look()
            // 계획이 고정돼 있으면 "다음 것"이 그대로 "지금 할 것"이 된다
            // (자동일 때 새 세트를 놓을 빈 곳이 없으면 붙이기만 하는 계획으로 바꾸는 것은 예외)
            if (next != null && view.now != null && !(guide.auto && next.endsWith("빈 곳"))) check(view.now!!.text == next) { "계획이 바뀜: $next → ${view.now!!.text}" }
        }
        return this
    }
}
