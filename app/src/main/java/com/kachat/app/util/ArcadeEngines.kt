package com.kachat.app.util

// KaPlay's arcade (owner's call, 2026-11-23; iOS 518fdc8c `Services/ArcadeEngines.swift`): Snake,
// 2048 and Blocks (2026-12-25, iOS 5f571d4d), native to K. Every game is seeded and deterministic, so a finished game's stamp (its
// seed and its moves, `ArcadeStamp`) replays to the same score anywhere: the indexer checks a
// score by playing it again (ARCADE.md). Nothing here knows about time or the screen: the screens
// drive these engines and draw them.

/** The arcade's games. [raw] is the stamp's `game` and the challenge link's host. */
enum class ArcadeGame(val raw: String) {
    SNAKE("snake"),
    G2048("2048"),
    BLOCKS("blocks");

    companion object {
        fun fromRaw(raw: String?): ArcadeGame? = entries.firstOrNull { it.raw == raw }
    }
}

/**
 * SplitMix64: the arcade's only source of chance. The same seed gives the same game, on any
 * device and in the indexer (ARCADE.md §2). The state is a `UInt64` held in a [Long]: the
 * arithmetic wraps the same, and the shifts are unsigned.
 */
class ArcadeRandom(seed: Long) {
    var state: Long = seed
        private set

    fun next(): Long {
        state += GOLDEN
        var z = state
        z = (z xor (z ushr 30)) * MIX_1
        z = (z xor (z ushr 27)) * MIX_2
        return z xor (z ushr 31)
    }

    /** 0 until [n] (n > 0), as `next() % n` on the unsigned value. */
    fun below(n: Int): Int = java.lang.Long.remainderUnsigned(next(), n.toLong()).toInt()

    /** The same generator, drawing the same numbers from here on (iOS copies the struct). */
    fun copy(): ArcadeRandom = ArcadeRandom(0).also { it.state = state }

    companion object {
        private const val GOLDEN = -0x61c8864680b583ebL // 0x9E3779B97F4A7C15
        private const val MIX_1 = -0x40a7b892e31b1a47L // 0xBF58476D1CE4E5B9
        private const val MIX_2 = -0x6b2fb644ecceee15L // 0x94D049BB133111EB

        /** A fresh seed for a new game. */
        fun newSeed(): Long = java.security.SecureRandom().nextLong()

        /** 16 lowercase hex digits. */
        fun hex(seed: Long): String = java.lang.Long.toHexString(seed).padStart(16, '0')

        /** The seed a stamp wrote, or null when it isn't 16 hex digits. */
        fun seed(fromHex: String): Long? {
            if (fromHex.length != 16) return null
            return fromHex.toULongOrNull(16)?.toLong()
        }
    }
}

enum class ArcadeDirection(val letter: Char, val dx: Int, val dy: Int) {
    UP('U', 0, -1),
    DOWN('D', 0, 1),
    LEFT('L', -1, 0),
    RIGHT('R', 1, 0);

    val opposite: ArcadeDirection
        get() = when (this) {
            UP -> DOWN
            DOWN -> UP
            LEFT -> RIGHT
            RIGHT -> LEFT
        }

    companion object {
        fun fromLetter(letter: Char): ArcadeDirection? = entries.firstOrNull { it.letter == letter }
    }
}

// MARK: - Snake (ARCADE.md §3)

/**
 * A 16 by 16 board. The snake starts three long at (6,8), (5,8), (4,8), heading right. Each tick
 * it takes the turn queued for that tick (if any), moves one cell, and either eats the apple
 * (grows by one, score +1, a new apple) or moves its tail along. Hitting a wall or its own body
 * ends the game (the tail cell it is leaving doesn't count, unless it is eating).
 *
 * A value type on iOS: [copy] gives the screen a new instance to draw after every tick.
 */
class SnakeEngine private constructor(
    body: List<Cell>,
    heading: ArcadeDirection,
    food: Cell?,
    score: Int,
    ticks: Int,
    isOver: Boolean,
    turns: List<Turn>,
    private val random: ArcadeRandom,
) {
    data class Cell(val x: Int, val y: Int)

    data class Turn(val tick: Int, val direction: ArcadeDirection)

    var body: List<Cell> = body
        private set
    var heading: ArcadeDirection = heading
        private set
    var food: Cell? = food
        private set
    var score: Int = score
        private set
    var ticks: Int = ticks
        private set
    var isOver: Boolean = isOver
        private set
    /** The turns taken, as the stamp writes them: "12R 30U" (the tick it was taken on, then the
     *  direction). */
    var turns: List<Turn> = turns
        private set

    constructor(seed: Long) : this(
        body = listOf(Cell(6, 8), Cell(5, 8), Cell(4, 8)),
        heading = ArcadeDirection.RIGHT,
        food = null,
        score = 0,
        ticks = 0,
        isOver = false,
        turns = emptyList(),
        random = ArcadeRandom(seed),
    ) {
        placeFood()
    }

    val head: Cell get() = body[0]

    /** Whether [direction] would be taken now: not the way it is already going, nor straight back. */
    fun canTurn(direction: ArcadeDirection): Boolean = direction != heading && direction != heading.opposite

    /** One step. [turn], if it can be taken, is taken first and recorded. */
    fun tick(turn: ArcadeDirection? = null): Boolean {
        if (isOver) return false
        if (turn != null && canTurn(turn)) {
            heading = turn
            turns = turns + Turn(ticks, turn)
        }
        ticks += 1
        val next = Cell(head.x + heading.dx, head.y + heading.dy)
        val eating = next == food
        if (next.x < 0 || next.x >= WIDTH || next.y < 0 || next.y >= HEIGHT) {
            isOver = true
            return false
        }
        val blocking = if (eating) body else body.dropLast(1)
        if (next in blocking) {
            isOver = true
            return false
        }
        val moved = ArrayList<Cell>(body.size + 1)
        moved.add(next)
        moved.addAll(body)
        if (eating) {
            body = moved
            score += 1
            placeFood()
        } else {
            moved.removeAt(moved.lastIndex)
            body = moved
        }
        return true
    }

    /** The apple goes on one of the empty cells, counted row by row from the top left. */
    private fun placeFood() {
        val taken = body.toHashSet()
        val empty = ArrayList<Cell>(WIDTH * HEIGHT)
        for (y in 0 until HEIGHT) {
            for (x in 0 until WIDTH) {
                val cell = Cell(x, y)
                if (cell !in taken) empty.add(cell)
            }
        }
        food = if (empty.isEmpty()) null else empty[random.below(empty.size)]
        if (empty.isEmpty()) isOver = true
    }

    val movesText: String get() = turns.joinToString(" ") { "${it.tick}${it.direction.letter}" }

    /** A copy to hand the screen (iOS's struct is copied on every change). */
    fun copy(): SnakeEngine = SnakeEngine(body, heading, food, score, ticks, isOver, turns, random.copy())

    data class Replay(val score: Int, val ticks: Int)

    companion object {
        const val WIDTH = 16
        const val HEIGHT = 16

        /** A game can't take more ticks than this without its turns making it loop forever. */
        private const val TICK_LIMIT = 1_000_000

        /** Replays a stamp: the score it really reaches, or null when the moves don't make a game. */
        fun replay(seed: Long, moves: String): Replay? {
            val turns = HashMap<Int, ArcadeDirection>()
            var lastTick = -1
            for (token in moves.split(' ')) {
                if (token.isEmpty()) continue
                val direction = ArcadeDirection.fromLetter(token.last()) ?: return null
                val tick = token.dropLast(1).toIntOrNull() ?: return null
                if (tick <= lastTick) return null
                turns[tick] = direction
                lastTick = tick
            }
            val game = SnakeEngine(seed)
            while (!game.isOver && game.ticks < TICK_LIMIT) {
                val turn = turns[game.ticks]
                if (turn != null) {
                    if (!game.canTurn(turn)) return null
                    game.tick(turn)
                } else {
                    game.tick()
                }
            }
            return if (game.isOver) Replay(game.score, game.ticks) else null
        }
    }
}

// MARK: - 2048 (ARCADE.md §4)

/**
 * A 4 by 4 board. Two tiles to start, then one after every move that changes the board: on one
 * of the empty cells (counted row by row from the top left), a 4 one time in ten, else a 2. A move
 * slides every tile as far as it goes and merges equal pairs once each, nearest the wall first;
 * each merge adds the new tile to the score. A move that changes nothing isn't a move. The game
 * is over when no move changes the board.
 */
class Game2048Engine private constructor(
    tiles: IntArray,
    score: Int,
    moves: String,
    isOver: Boolean,
    lastSpawn: Int?,
    private val random: ArcadeRandom,
) {
    /** Row by row: `tiles[y * 4 + x]`, 0 for empty. */
    private val cells: IntArray = tiles
    val tiles: List<Int> get() = cells.toList()
    var score: Int = score
        private set
    var moves: String = moves
        private set
    var isOver: Boolean = isOver
        private set
    /** Where the last tile appeared, for the screen's pop. */
    var lastSpawn: Int? = lastSpawn
        private set

    constructor(seed: Long) : this(IntArray(SIZE * SIZE), 0, "", false, null, ArcadeRandom(seed)) {
        spawn()
        spawn()
    }

    val bestTile: Int get() = cells.maxOrNull() ?: 0

    /** Plays [direction]; false (and nothing recorded) when it changes nothing. */
    fun move(direction: ArcadeDirection): Boolean {
        if (isOver) return false
        var changed = false
        var gained = 0
        for (line in 0 until SIZE) {
            val indices = lineIndices(line, direction)
            val values = indices.map { cells[it] }
            val (merged, points) = slide(values)
            if (merged != values) {
                changed = true
                indices.forEachIndexed { i, index -> cells[index] = merged[i] }
            }
            gained += points
        }
        if (!changed) return false
        score += gained
        moves += direction.letter
        spawn()
        if (!canMove) isOver = true
        return true
    }

    val canMove: Boolean
        get() {
            if (0 in cells) return true
            for (y in 0 until SIZE) {
                for (x in 0 until SIZE) {
                    val value = cells[y * SIZE + x]
                    if (x + 1 < SIZE && cells[y * SIZE + x + 1] == value) return true
                    if (y + 1 < SIZE && cells[(y + 1) * SIZE + x] == value) return true
                }
            }
            return false
        }

    private fun spawn() {
        val empty = cells.indices.filter { cells[it] == 0 }
        if (empty.isEmpty()) {
            lastSpawn = null
            return
        }
        val cell = empty[random.below(empty.size)]
        cells[cell] = if (random.below(10) == 0) 4 else 2
        lastSpawn = cell
    }

    /** A copy to hand the screen (iOS's struct is copied on every change). */
    fun copy(): Game2048Engine = Game2048Engine(cells.copyOf(), score, moves, isOver, lastSpawn, random.copy())

    data class Replay(val score: Int, val isOver: Boolean)

    companion object {
        const val SIZE = 4

        /** The cells of one line, from the wall the tiles move toward. (The screen follows each
         *  tile along these to slide it.) */
        fun lineIndices(line: Int, direction: ArcadeDirection): List<Int> = (0 until SIZE).map { step ->
            when (direction) {
                ArcadeDirection.LEFT -> line * SIZE + step
                ArcadeDirection.RIGHT -> line * SIZE + (SIZE - 1 - step)
                ArcadeDirection.UP -> step * SIZE + line
                ArcadeDirection.DOWN -> (SIZE - 1 - step) * SIZE + line
            }
        }

        /** One line, slid toward its start: equal neighbours merge once each, the first pair first. */
        private fun slide(values: List<Int>): Pair<List<Int>, Int> {
            val tiles = values.filter { it != 0 }
            val out = ArrayList<Int>(SIZE)
            var points = 0
            var index = 0
            while (index < tiles.size) {
                if (index + 1 < tiles.size && tiles[index] == tiles[index + 1]) {
                    val merged = tiles[index] * 2
                    out.add(merged)
                    points += merged
                    index += 2
                } else {
                    out.add(tiles[index])
                    index += 1
                }
            }
            while (out.size < SIZE) out.add(0)
            return out to points
        }

        /** Replays a stamp: the score it reaches and whether it ended, or null when a move changes
         *  nothing (a real game never records one). */
        fun replay(seed: Long, moves: String): Replay? {
            val game = Game2048Engine(seed)
            for (letter in moves) {
                val direction = ArcadeDirection.fromLetter(letter) ?: return null
                if (!game.move(direction)) return null
            }
            return Replay(game.score, game.isOver)
        }
    }
}

// MARK: - Blocks (ARCADE.md §4b)

/**
 * A board 10 wide and 18 high (iOS 5f571d4d). Pieces of four squares come one at a time from the
 * top, dealt from shuffled bags of the seven shapes; a full row goes, and the game ends when a new
 * piece has no room. Called Blocks, with K's own look.
 *
 * Time isn't part of it: the screen decides when a piece falls ([fall]), and the stamp keeps only
 * where each piece went. The rules are on chain: they can't change.
 */
class BlocksEngine(seed: Long) {
    data class Cell(val x: Int, val y: Int)

    /** [x], [y]: the top left corner of the shape's box on the board; the box can hang over the side. */
    data class Piece(val kind: Int, val rotation: Int, val x: Int, val y: Int) {
        val cells: List<Cell> get() = SHAPES[kind][rotation].map { Cell(it.x + x, it.y + y) }
    }

    private val random = ArcadeRandom(seed)
    private val bag = ArrayDeque<Int>()
    private var board = IntArray(WIDTH * HEIGHT)
    /** This piece's own moves so far, kept only when a straight drop doesn't lead to the same place. */
    private val steps = StringBuilder()
    private val written = StringBuilder()

    /** Row by row: `cells[y * 10 + x]`, 0 for empty, else the shape's number + 1. */
    val cells: List<Int> get() = board.toList()
    // the piece falling is dealt before the one after it
    var piece: Piece = start(deal())
        private set
    var nextKind: Int = deal()
        private set
    var score = 0
        private set
    var rows = 0
        private set
    var pieces = 0
        private set
    var isOver = false
        private set
    /** Where each piece went, as the stamp writes it. */
    val moves: String get() = written.toString()

    /** Every ten rows is a level: faster, and worth more. */
    val level: Int get() = 1 + rows / 10

    /** Nothing under it to fall into. */
    val isResting: Boolean get() = !fits(moved(0, 1))

    /** Where it would land straight down from here. */
    val landing: Piece get() = dropped(piece)

    fun shift(dx: Int): Boolean {
        if (isOver || (dx != 1 && dx != -1) || !fits(moved(dx, 0))) return false
        piece = moved(dx, 0)
        steps.append(if (dx < 0) 'L' else 'R')
        return true
    }

    /** A quarter turn clockwise, nudged aside when there's no room for it where it is. */
    fun turn(): Boolean {
        if (isOver) return false
        for ((dx, dy) in NUDGES) {
            val tried = moved(dx, dy).copy(rotation = (piece.rotation + 1) % 4)
            if (fits(tried)) {
                piece = tried
                steps.append('C')
                return true
            }
        }
        return false
    }

    /** One row down, or fixed where it is when it can't: true when it was fixed. */
    fun fall(): Boolean {
        if (isOver) return false
        if (fits(moved(0, 1))) {
            piece = moved(0, 1)
            steps.append('D')
            return false
        }
        fix(record())
        return true
    }

    /** Straight down, and fixed there. */
    fun drop() {
        if (isOver) return
        while (fits(moved(0, 1))) {
            piece = moved(0, 1)
            steps.append('D')
        }
        fix(record())
    }

    // MARK: Inside

    /** The next shape: from the bag, a new one shuffled when it's empty. */
    private fun deal(): Int {
        if (bag.isEmpty()) {
            val fresh = IntArray(SHAPES.size) { it }
            for (i in fresh.lastIndex downTo 1) {
                val j = random.below(i + 1)
                val held = fresh[i]
                fresh[i] = fresh[j]
                fresh[j] = held
            }
            for (kind in fresh) bag.addLast(kind)
        }
        return bag.removeFirst()
    }

    private fun moved(dx: Int, dy: Int): Piece = piece.copy(x = piece.x + dx, y = piece.y + dy)

    private fun fits(piece: Piece): Boolean = SHAPES[piece.kind][piece.rotation].all { square ->
        val x = square.x + piece.x
        val y = square.y + piece.y
        x in 0 until WIDTH && y in 0 until HEIGHT && board[y * WIDTH + x] == 0
    }

    private fun dropped(from: Piece): Piece {
        var to = from
        while (true) {
            val below = to.copy(y = to.y + 1)
            if (!fits(below)) return to
            to = below
        }
    }

    /** What the stamp keeps of this piece: one character when dropping it straight down from the
     *  top, turned as it is, lands it in the same place; else its own moves in brackets. */
    private fun record(): String {
        val top = piece.copy(y = 0)
        if (fits(top) && dropped(top) == piece) {
            return DROP_ALPHABET[piece.rotation * WIDTH + piece.x + leftmost(piece.kind, piece.rotation)].toString()
        }
        return "($steps)"
    }

    private fun fix(record: String) {
        written.append(record)
        steps.setLength(0)
        pieces += 1
        for (cell in piece.cells) board[cell.y * WIDTH + cell.x] = piece.kind + 1
        val kept = (0 until HEIGHT).filter { y -> (0 until WIDTH).any { x -> board[y * WIDTH + x] == 0 } }
        val cleared = HEIGHT - kept.size
        if (cleared > 0) {
            // at the level it was cleared on
            score += ROW_POINTS[cleared] * level
            rows += cleared
            val after = IntArray(WIDTH * HEIGHT)
            kept.forEachIndexed { i, y -> board.copyInto(after, (cleared + i) * WIDTH, y * WIDTH, (y + 1) * WIDTH) }
            board = after
        }
        piece = start(nextKind)
        nextKind = deal()
        if (!fits(piece) || written.length >= MOVES_LIMIT) isOver = true
    }

    /** Plays one straight drop as the stamp writes it; false when it can't be. */
    private fun replayDrop(letter: Char): Boolean {
        val place = DROP_ALPHABET.indexOf(letter)
        if (place < 0) return false
        val rotation = place / WIDTH
        val top = Piece(piece.kind, rotation, place % WIDTH - leftmost(piece.kind, rotation), 0)
        if (!fits(top)) return false
        piece = dropped(top)
        fix(letter.toString())
        return true
    }

    /** Plays one piece's own moves as the stamp writes them; false when one isn't possible, or the
     *  piece would be left hanging. */
    private fun replaySteps(moves: String): Boolean {
        for (letter in moves) {
            val done = when (letter) {
                'L' -> shift(-1)
                'R' -> shift(1)
                'C' -> turn()
                // resting, a fall would fix it instead
                'D' -> !isResting && !fall()
                else -> false
            }
            if (!done) return false
        }
        if (!isResting) return false
        fix("($moves)")
        return true
    }

    data class Replay(val score: Int, val rows: Int, val pieces: Int)

    companion object {
        const val WIDTH = 10
        const val HEIGHT = 18

        /** The stamp has to fit in one transaction: a game this long ends with the piece that
         *  reaches it. */
        const val MOVES_LIMIT = 12_000

        /** The four turns of each shape in its own box, each a quarter turn clockwise of the one
         *  before. */
        val SHAPES: List<List<List<Cell>>> = listOf(
            4 to listOf(Cell(0, 1), Cell(1, 1), Cell(2, 1), Cell(3, 1)),
            2 to listOf(Cell(0, 0), Cell(1, 0), Cell(0, 1), Cell(1, 1)),
            3 to listOf(Cell(1, 0), Cell(0, 1), Cell(1, 1), Cell(2, 1)),
            3 to listOf(Cell(1, 0), Cell(2, 0), Cell(0, 1), Cell(1, 1)),
            3 to listOf(Cell(0, 0), Cell(1, 0), Cell(1, 1), Cell(2, 1)),
            3 to listOf(Cell(0, 0), Cell(0, 1), Cell(1, 1), Cell(2, 1)),
            3 to listOf(Cell(2, 0), Cell(0, 1), Cell(1, 1), Cell(2, 1)),
        ).map { (box, first) ->
            generateSequence(first) { turn -> turn.map { Cell(box - 1 - it.y, it.x) } }.take(4).toList()
        }
        private val START_X = intArrayOf(3, 4, 3, 3, 3, 3, 3)

        /** Where a turn that doesn't fit is tried next, in this order. */
        private val NUDGES = listOf(0 to 0, -1 to 0, 1 to 0, 0 to -1, -2 to 0, 2 to 0)

        /** Points for 1, 2, 3 and 4 rows at once, times the level. */
        private val ROW_POINTS = intArrayOf(0, 10, 30, 60, 100)

        /** A straight drop in the stamp: one character for the turn and the leftmost column. */
        private const val DROP_ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcd"

        private fun start(kind: Int): Piece = Piece(kind, 0, START_X[kind], 0)

        private fun leftmost(kind: Int, rotation: Int): Int = SHAPES[kind][rotation].minOf { it.x }

        /** Replays a stamp: what the game really reaches, or null when a piece can't go where it
         *  says, one comes after the end, or the game isn't over when they run out. */
        fun replay(seed: Long, moves: String): Replay? {
            val game = BlocksEngine(seed)
            var at = 0
            while (at < moves.length) {
                if (game.isOver) return null
                if (moves[at] == '(') {
                    val end = moves.indexOf(')', at)
                    if (end < 0 || !game.replaySteps(moves.substring(at + 1, end))) return null
                    at = end + 1
                } else {
                    if (!game.replayDrop(moves[at])) return null
                    at += 1
                }
            }
            return if (game.isOver) Replay(game.score, game.rows, game.pieces) else null
        }
    }
}
