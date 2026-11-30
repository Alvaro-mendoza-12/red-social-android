import {
  createChess, checkerActions, playCheckers, lineBoardActions, playLineBoard,
  reversiActions, playReversi, ludoActions, ludoSafe, ludoTrackIndex,
} from './board-rules.js'

const directions = [[1, 0], [0, 1], [1, 1], [1, -1]]
const corners = [0, 7, 56, 63]
const pieceValue = { p: 100, n: 320, b: 335, r: 500, q: 945, k: 0 }
const lineValue = [0, 2, 13, 86, 560, 4000]
const win = 100_000
const deadlineReached = Symbol('search complete')
const profiles = {
  chess: { hard: [2, 1500], impossible: [4, 4200] },
  checkers: { hard: [4, 2400], impossible: [7, 9500] },
  tic_tac_toe: { hard: [4, 3500] },
  connect_four: { hard: [4, 2900], impossible: [7, 18000] },
  gomoku: { hard: [3, 550], impossible: [5, 2800] },
  reversi: { hard: [3, 2400], impossible: [6, 8500] },
}

function nonChessTurn(game) { return game.turn }

function simulate(board, action, play) {
  const next = { ...board, board: board.board.slice(), history: [] }
  if (board.positions) next.positions = { ...board.positions }
  play(next, action)
  return next
}

function gridCenter(position, width, height) {
  return (width + height - 2) / 2 - Math.abs(position % width - (width - 1) / 2)
    - Math.abs(Math.floor(position / width) - (height - 1) / 2)
}

function lineWindows({ width, height, goal }) {
  const result = []
  for (let row = 0; row < height; row++) for (let col = 0; col < width; col++) {
    for (const [dx, dy] of directions) {
      const x = col + (goal - 1) * dx, y = row + (goal - 1) * dy
      if (x < 0 || x >= width || y < 0 || y >= height) continue
      result.push(Array.from({ length: goal }, (_, n) => (row + n * dy) * width + col + n * dx))
    }
  }
  return result
}

function lineEvaluation(windows, { board, width, gravity }, own) {
  let score = 0
  for (const line of windows) {
    let allies = 0, rivals = 0, playable = 0
    for (const index of line) {
      const side = board[index]
      if (side === own) allies++
      else if (side !== null) rivals++
      else if (!gravity || index + width >= board.length || board[index + width] !== null) playable++
      if (allies && rivals) break
    }
    if (!allies || !rivals) score += (lineValue[allies] - lineValue[rivals]) * (playable ? 1 : .55)
  }
  return score
}

function lineAt(game, position, side) {
  const x = position % game.width, y = Math.floor(position / game.width)
  let score = 0
  for (const [dx, dy] of directions) {
    let pieces = 1, openEnds = 0
    for (const dir of [-1, 1]) {
      for (let col = x + dx * dir, row = y + dy * dir;
        col >= 0 && col < game.width && row >= 0 && row < game.height; col += dx * dir, row += dy * dir) {
        const value = game.board[row * game.width + col]
        if (value === side) { pieces++; continue }
        if (value === null) openEnds++
        break
      }
    }
    if (pieces >= game.goal) return win
    if (openEnds) score += lineValue[pieces] * (openEnds === 2 ? 2 : 1)
  }
  return score
}

function lineStrategy(kind, game, level) {
  const windows = lineWindows(game)
  return {
    turn: nonChessTurn,
    moves: lineBoardActions,
    next: (position, move) => simulate(position, move, playLineBoard),
    score: (position, own) => lineEvaluation(windows, position, own),
    order: (position, move) => lineAt(position, move, position.turn) * 2 +
      lineAt(position, move, 1 - position.turn) * 1.6 + gridCenter(move, position.width, position.height) / 2,
    maxBranch: kind === 'gomoku' ? (level === 'impossible' ? 11 : 8) : Infinity,
  }
}

function checkerStrategy() {
  return {
    turn: nonChessTurn,
    moves: checkerActions,
    next: (game, move) => simulate(game, move, (copy, action) => playCheckers(copy, action.from, action.to)),
    score: (game, own) => game.board.reduce((score, piece, position) => {
      if (!piece) return score
      const rank = position >> 3
      const advance = piece.side === 0 ? 7 - rank : rank
      const strength = (piece.king ? 177 : 100 + advance * 4) + gridCenter(position, 8, 8) * 2
      return score + (piece.side === own ? strength : -strength)
    }, 0),
    order: (game, move) => (move.capture === null ? 0 : game.board[move.capture].king ? 170 : 100) +
      (game.board[move.from].king ? 0 : Math.floor(move.to / 8) === 7 * game.turn ? 85 : 0) +
      gridCenter(move.to, 8, 8) * 3,
  }
}

function reversiSquare(game, position) {
  if (corners.includes(position)) return 95
  const col = position % 8, row = position >> 3
  const corner = corners.find(index => Math.abs(col - index % 8) <= 1 && Math.abs(row - (index >> 3)) <= 1)
  if (corner !== undefined && game.board[corner] === null) return -40
  return col === 0 || col === 7 || row === 0 || row === 7 ? 14 : 0
}

function reversiStrategy() {
  return {
    turn: nonChessTurn,
    moves: reversiActions,
    next: (game, move) => simulate(game, move, playReversi),
    score: (game, own) => {
      const empty = game.board.filter(side => side === null).length
      const chips = game.board.reduce((score, side, position) => side === null ? score :
        score + (side === own ? 1 : -1) * (reversiSquare(game, position) + (empty <= 14 ? 7 : 1)), 0)
      return chips + 9 * (reversiActions(game, own).length - reversiActions(game, 1 - own).length)
    },
    order: reversiSquare,
  }
}

function chessStrategy() {
  return {
    turn: game => Number(game.board.turn() === 'b'),
    moves: game => game.board.moves({ verbose: true }),
    next: (_, move) => {
      if (move.san.endsWith('#')) return { outcome: { winner: Number(move.color === 'b') } }
      const game = createChess()
      game.board.load(move.after)
      return game
    },
    score: (game, own) => {
      if (game.board.isInsufficientMaterial()) return 0
      return game.board.board().flat().reduce((total, piece, position) => {
        if (!piece) return total
        const side = Number(piece.color === 'b')
        const advance = side === 0 ? 6 - (position >> 3) : (position >> 3) - 1
        const center = gridCenter(position, 8, 8)
        const placement = piece.type === 'p' ? advance * 6 + center * 3 :
          'nb'.includes(piece.type) ? center * 8 : piece.type === 'k' ? -center * 4 : center
        return total + (side === own ? 1 : -1) * (pieceValue[piece.type] + placement)
      }, 0)
    },
    order: (_, move) => (move.san.endsWith('#') ? win : move.san.endsWith('+') ? 32 : 0) +
      (pieceValue[move.captured] || 0) * 8 - (move.captured ? pieceValue[move.piece] : 0) +
      (pieceValue[move.promotion] || 0) * 4 + gridCenter((8 - Number(move.to[1])) * 8 + move.to.charCodeAt(0) - 97, 8, 8),
  }
}

function ordered(strategy, position) {
  return strategy.moves(position).map(move => ({ move, rank: strategy.order(position, move) }))
    .sort((a, b) => b.rank - a.rank).slice(0, strategy.maxBranch ?? Infinity).map(item => item.move)
}

function gameSearch(kind, game, level, strategy, timeBudget) {
  const actions = ordered(strategy, game)
  if (actions.length <= 1) return actions[0]
  const own = strategy.turn(game)
  const [maxDepth, maxNodes] = profiles[kind][level]
  const deadline = performance.now() + timeBudget
  let nodes = 0

  function search(position, depth, alpha, beta, ply) {
    if (++nodes > maxNodes || performance.now() >= deadline) throw deadlineReached
    if (position.outcome) return position.outcome.winner == null ? 0 :
      (position.outcome.winner === own ? 1 : -1) * (win - ply)
    if (depth === 0) return strategy.score(position, own)
    const moves = ordered(strategy, position)
    if (!moves.length) return 0
    const maximizing = strategy.turn(position) === own
    let best = maximizing ? -Infinity : Infinity
    for (const move of moves) {
      const value = search(strategy.next(position, move), depth - 1, alpha, beta, ply + 1)
      if (maximizing) { best = Math.max(best, value); alpha = Math.max(alpha, best) }
      else { best = Math.min(best, value); beta = Math.min(beta, best) }
      if (alpha >= beta) break
    }
    return best
  }
  let best = actions[0]
  for (let depth = 1; depth <= maxDepth; depth++) {
    let bestValue = -Infinity, candidate = best
    try {
      for (const move of [best, ...actions.filter(action => action !== best)]) {
        const value = search(strategy.next(game, move), depth - 1, bestValue, Infinity, 1)
        if (value > bestValue) { bestValue = value; candidate = move }
      }
    } catch (error) {
      if (error !== deadlineReached) throw error
      break
    }
    best = candidate
    if (bestValue >= win - depth) break
  }
  return best
}

const winningMasks = [7, 56, 448, 73, 146, 292, 273, 84]

function perfectTicTacToe(game) {
  const own = game.turn
  const masks = [0, 0]
  game.board.forEach((side, index) => { if (side !== null) masks[side] |= 1 << index })
  const memo = new Map()
  function evaluate(first, second, turn, depth) {
    if (winningMasks.some(mask => (first & mask) === mask)) return (own === 0 ? 1 : -1) * (10 - depth)
    if (winningMasks.some(mask => (second & mask) === mask)) return (own === 1 ? 1 : -1) * (10 - depth)
    if ((first | second) === 511) return 0
    const key = first | (second << 9) | (turn << 18)
    if (memo.has(key)) return memo.get(key)
    let best = turn === own ? -Infinity : Infinity
    for (let bit = 1; bit < 512; bit <<= 1) {
      if ((first | second) & bit) continue
      const value = evaluate(first | (turn === 0 ? bit : 0), second | (turn === 1 ? bit : 0), 1 - turn, depth + 1)
      best = turn === own ? Math.max(best, value) : Math.min(best, value)
    }
    memo.set(key, best)
    return best
  }
  let best, score = -Infinity
  for (const move of [4, 0, 2, 6, 8, 1, 3, 5, 7]) {
    if (game.board[move] !== null) continue
    const bit = 1 << move
    const value = evaluate(masks[0] | (own === 0 ? bit : 0), masks[1] | (own === 1 ? bit : 0), 1 - own, 1)
    if (value > score) { best = move; score = value }
  }
  return best
}

function ludoScore(game, move, level) {
  const start = game.pieces[game.turn][move.token]
  if (move.to === 56) return 160
  const target = ludoTrackIndex(game, game.turn, move.to)
  let captures = 0, exposed = 0
  if (target !== null && !ludoSafe.has(target)) {
    game.pieces.forEach((pieces, side) => {
      if (side === game.turn || game.rankings.includes(side)) return
      for (const progress of pieces) {
        const index = ludoTrackIndex(game, side, progress)
        if (index === target) captures++
        else if (index !== null) {
          const distance = (target - index + 52) % 52
          if (distance <= 6 && progress + distance <= 50) exposed++
        }
      }
    })
  }
  const safe = target === null || ludoSafe.has(target)
  return (start === -1 ? 28 : move.to * .58) + captures * 85 + (safe ? 15 : 0) -
    exposed * (level === 'impossible' ? 17 + move.to / 5 : 5)
}

function chooseEasy(actions, score, random) {
  const best = actions.map(move => ({ move, score: score(move) })).sort((a,b) => b.score - a.score)
  return best[Math.floor(random() * Math.ceil(best.length * .65))]?.move
}

export function snapshotBotGame(kind, game) {
  return kind === 'chess' ? { fen: game.board.fen(), outcome: game.outcome } : game
}

export function chooseBotMove(kind, position, level, { random = Math.random, timeBudget } = {}) {
  if (position.outcome) return undefined
  if (kind === 'ludo') {
    const choices = ludoActions(position)
    const score = move => ludoScore(position, move, level)
    if (level === 'easy') return chooseEasy(choices, score, random)
    return choices.sort((a,b) => score(b) - score(a))[0]
  }
  let game = position
  if (kind === 'chess' && position.fen) {
    game = createChess()
    game.board.load(position.fen)
  }
  if (kind === 'tic_tac_toe' && level === 'impossible') return perfectTicTacToe(game)
  const strategy = kind === 'chess' ? chessStrategy() : kind === 'checkers' ? checkerStrategy() :
    kind === 'reversi' ? reversiStrategy() : lineStrategy(kind, game, level)
  if (level === 'easy') return chooseEasy(strategy.moves(game), move => strategy.order(game, move), random)
  return gameSearch(kind, game, level, strategy, timeBudget ?? (level === 'impossible' ? 800 : 325))
}

if (typeof WorkerGlobalScope !== 'undefined' && self instanceof WorkerGlobalScope) {
  self.onmessage = ({ data }) => {
    const { kind, position, level } = data
    self.postMessage(chooseBotMove(kind, position, level))
  }
}
