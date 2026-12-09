'use strict';
// Override window.CHESS_API_URL before this script when hosting the frontend separately.
const API = window.CHESS_API_URL || (location.protocol === 'file:' ? 'https://chess-2u5e.onrender.com' : location.origin);
const $ = id => document.getElementById(id);
let game = { pieces: initialPieces(), legalMoves: {}, turn: 'white', status: 'ONGOING', inCheck: false };
let side = 'white', orientation = 'white', selected = null, started = false, busy = false;
let lastMove = [], journal = [], pendingPromotion = null, pointer = null, connected = true;
let analysisEnabled = false, analysisData = null, analysisContext = 'current', analysisGeneration = 0;
const board = $('board');
const names = { P: 'pawn', N: 'knight', B: 'bishop', R: 'rook', Q: 'queen', K: 'king' };

function initialPieces() {
  const pieces = {}, back = 'RNBQKBNR';
  for (let i = 0; i < 8; i++) {
    const f = 'abcdefgh'[i];
    pieces[f + '1'] = 'w' + back[i]; pieces[f + '2'] = 'wP';
    pieces[f + '7'] = 'bP'; pieces[f + '8'] = 'b' + back[i];
  }
  return pieces;
}
function playable() { return connected && started && !busy && !pendingPromotion && game.status === 'ONGOING' && game.turn === side; }
function owned(square) { return game.pieces[square]?.[0] === side[0]; }
function legal(from, to) { return (game.legalMoves[from] || []).includes(to); }
function label(square) {
  const p = game.pieces[square];
  return `${square}${p ? ', ' + (p[0] === 'w' ? 'White ' : 'Black ') + names[p[1]] : ', empty'}`;
}
function renderBoard() {
  const files = [...'abcdefgh'], ranks = [8,7,6,5,4,3,2,1];
  if (orientation === 'black') { files.reverse(); ranks.reverse(); }
  board.replaceChildren();
  board.setAttribute('aria-label', `Chessboard, ${orientation === 'white' ? 'White' : 'Black'} at the bottom`);
  for (const rank of ranks) for (const file of files) {
    const square = file + rank, p = game.pieces[square];
    const cell = document.createElement('button');
    cell.type = 'button'; cell.dataset.square = square;
    cell.className = 'square' + ((file.charCodeAt(0) - 97 + rank) % 2 ? ' dark' : '');
    cell.setAttribute('aria-label', label(square));
    if (p) {
      const image = document.createElement('img');
      image.src = `img/chesspieces/wikipedia/${p}.png`; image.alt = ''; image.draggable = false;
      cell.append(image);
    }
    if (rank === ranks[7]) addCoordinate(cell, file, 'file');
    if (file === files[0]) addCoordinate(cell, rank, 'rank');
    board.append(cell);
  }
  decorateBoard();
}
function addCoordinate(cell, text, kind) {
  const span = document.createElement('span'); span.className = 'coordinate ' + kind;
  span.textContent = text; span.setAttribute('aria-hidden', 'true'); cell.append(span);
}
function decorateBoard() {
  board.classList.toggle('playable', playable()); board.classList.toggle('busy', busy);
  board.setAttribute('aria-busy', String(busy));
  for (const cell of board.children) {
    const sq = cell.dataset.square;
    cell.classList.toggle('selected', sq === selected);
    cell.classList.toggle('owned', owned(sq));
    cell.classList.toggle('occupied', !!game.pieces[sq]);
    cell.classList.toggle('legal', !!selected && legal(selected, sq) && playable());
    cell.classList.toggle('last-move', lastMove.includes(sq));
    cell.classList.toggle('in-check', game.inCheck && game.pieces[sq] === game.turn[0] + 'K');
    cell.setAttribute('aria-pressed', String(sq === selected));
  }
}
function setBusy(value) {
  busy = value; $('newGame').disabled = value;
  document.querySelectorAll('[data-side]').forEach(b => b.disabled = value);
  decorateBoard(); renderStatus();
  renderAnalysis();
  if (!value && analysisEnabled && !analysisData && started && connected) void loadAnalysis();
}
function renderStatus() {
  let title = 'New game', detail = 'Choose a side to start.';
  if (started) {
    if (game.status === 'CHECKMATE') {
      title = 'Checkmate'; detail = `Checkmate. ${game.turn === 'white' ? 'Black' : 'White'} wins.`;
    } else if (game.status === 'STALEMATE') {
      title = 'Stalemate'; detail = 'The game is a draw.';
    } else if (!connected) {
      title = 'Connection interrupted'; detail = 'Reconnect to continue.';
    } else if (busy) {
      title = game.turn !== side ? 'Engine thinking…' : 'Updating…'; detail = '';
    } else {
      title = game.turn === side ? 'Your turn' : 'Engine to move';
      detail = game.inCheck ? 'Check.' : '';
    }
  }
  $('status').textContent = title; $('statusDetail').textContent = detail; $('statusDetail').hidden = !detail;
  $('playerTurn').hidden = !started || game.status !== 'ONGOING' || game.turn !== side;
  $('opponentTurn').hidden = !started || game.status !== 'ONGOING' || game.turn === side;
  $('playerColour').textContent = side.toUpperCase();
  $('opponentColour').textContent = side === 'white' ? 'BLACK' : 'WHITE';
  $('newGame').textContent = 'New game';
}
function scoreText(score) {
  if (!score) return '—';
  if (score.mate != null) return score.mate === 0 ? 'Mate' : `${score.mate < 0 ? '−' : '+'}M${Math.abs(score.mate)}`;
  const pawns = score.centipawns / 100;
  return (pawns > 0 ? '+' : '') + pawns.toFixed(2);
}
function renderAnalysis() {
  $('analysisPanel').hidden = !analysisEnabled;
  $('refreshAnalysis').disabled = !started || busy;
  if (!analysisEnabled) return;
  $('evaluation').textContent = scoreText(analysisData?.evaluation);
  $('analysisDepth').textContent = `${analysisData ? 'Depth ' + analysisData.depth + (analysisData.elapsedMs != null ? ' · ' + (analysisData.elapsedMs / 1000).toFixed(1) + 's' : '') + ' · ' : ''}+ White / − Black`;
  const list = $('analysisLines'); list.replaceChildren();
  if (!analysisData) {
    $('analysisContext').textContent = !started ? 'Start a game to analyse.' : busy ? 'Waiting for search…' : 'Analysing…';
    return;
  }
  $('analysisContext').textContent = `${analysisContext === 'engine' ? 'Last engine search' : 'Current position'} · ${analysisData.turn === 'white' ? 'White' : 'Black'} to move`;
  for (const [i, line] of analysisData.lines.entries()) {
    const row = document.createElement('div'); row.className = 'analysis-line';
    const number = document.createElement('span'); number.className = 'line-number'; number.textContent = i + 1;
    const score = document.createElement('span'); score.className = 'line-score'; score.textContent = scoreText(line.evaluation);
    const moves = document.createElement('span'); moves.className = 'line-moves'; moves.textContent = line.san.join(' ');
    row.append(number, score, moves); list.append(row);
  }
  if (!analysisData.lines.length) {
    const text = document.createElement('p'); text.textContent = 'No legal moves.'; list.append(text);
  }
}
function clearAnalysis() { analysisGeneration++; analysisData = null; renderAnalysis(); }
async function loadAnalysis() {
  if (!analysisEnabled || !started || busy) return;
  const generation = ++analysisGeneration;
  analysisData = null; renderAnalysis(); $('refreshAnalysis').disabled = true;
  try {
    const response = await request('/analysis');
    const data = await response.json();
    if (!analysisEnabled || generation !== analysisGeneration) return;
    analysisData = data; analysisContext = 'current'; renderAnalysis();
  } catch (error) {
    if (analysisEnabled && generation === analysisGeneration) {
      $('analysisContext').textContent = error.message;
    }
  } finally {
    if (generation === analysisGeneration) $('refreshAnalysis').disabled = !started || busy;
  }
}
async function request(path, options = {}) {
  const response = await fetch(API + '/chess' + path, { cache: 'no-store', ...options });
  if (!response.ok) throw new Error(`The server could not complete that action (${response.status}).`);
  return response;
}
async function sync() {
  const response = await request('/state');
  const next = await response.json();
  if (!next.pieces || !next.legalMoves || !['white', 'black'].includes(next.turn)) throw new Error('Unexpected game response. Please reconnect.');
  game = next; connected = true;
  journal = next.history || [];
  const last = journal[journal.length - 1]; lastMove = last ? [last.from, last.to] : [];
  renderBoard(); renderStatus(); renderJournal();
}
function clearError() { $('error').hidden = true; $('retry').hidden = true; }
function showError(error) {
  $('error').textContent = error.message || 'Connection interrupted. Please reconnect.';
  $('error').hidden = false; $('retry').hidden = !started;
}
async function startGame(chosenSide) {
  if (busy) return;
  clearError(); clearAnalysis(); setBusy(true); $('newGameDialog').close();
  try {
    await request('/start', { method: 'POST' });
    side = chosenSide; orientation = side; selected = null; lastMove = []; journal = []; started = true; connected = false;
    renderJournal(); await sync();
    if (game.turn !== side) await engineMove();
  } catch (error) { showError(error); }
  finally { setBusy(false); }
}
function renderJournal() {
  const list = $('moveList'); list.replaceChildren();
  if (!journal.length) { const p = document.createElement('p'); p.className = 'empty-journal'; p.textContent = 'No moves yet.'; list.append(p); }
  for (let i = 0; i < journal.length; i += 2) {
    const row = document.createElement('div'); row.className = 'move-row';
    for (const [column, text] of [String(i / 2 + 1).padStart(2, '0'), journal[i].san, journal[i+1]?.san || ''].entries()) {
      const span = document.createElement('span'); span.textContent = text;
      if ((column === 1 && i === journal.length - 1) || (column === 2 && i + 1 === journal.length - 1)) span.className = 'latest';
      row.append(span);
    }
    list.append(row);
  }
  $('moveCount').textContent = `${journal.length} ${journal.length === 1 ? 'move' : 'moves'}`;
  list.scrollTop = list.scrollHeight;
}
async function engineMove() {
  if (game.status !== 'ONGOING' || game.turn === side) return;
  const withAnalysis = analysisEnabled;
  const response = await request('/aiMove' + (withAnalysis ? '?includeAnalysis=true' : ''), { method: 'POST' });
  const result = withAnalysis ? await response.json() : null;
  await sync();
  if (analysisEnabled && result?.analysis) {
    analysisGeneration++; analysisData = result.analysis; analysisContext = 'engine'; renderAnalysis();
  }

}
async function submitMove(from, to, promotion = null) {
  if (!playable() || !legal(from, to)) return;
  selected = null; clearError(); clearAnalysis(); setBusy(true);
  try {
    const point = square => ({ x: Number(square[1]) - 1, y: square.charCodeAt(0) - 97 });
    await request('/move' + (promotion ? '?promotion=' + promotion : ''), {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ from: point(from), to: point(to) })
    });
    await sync(); await engineMove();
  } catch (error) {
    // A lost response may follow a successful move. Refresh before allowing further input.
    try { await sync(); } catch { connected = false; }
    showError(error);
  } finally { setBusy(false); }
}
function attemptMove(from, to) {
  if (!playable() || !legal(from, to)) return;
  const p = game.pieces[from];
  if (p[1] === 'P' && (to[1] === '8' || to[1] === '1')) {
    pendingPromotion = { from, to }; selected = null; decorateBoard();
    const choices = $('promotionChoices'); choices.replaceChildren();
    for (const [type, name] of [['Q','Queen'],['R','Rook'],['B','Bishop'],['N','Knight']]) {
      const button = document.createElement('button'); button.setAttribute('aria-label', 'Promote to ' + name);
      const image = document.createElement('img'); image.src = `img/chesspieces/wikipedia/${p[0]}${type}.png`; image.alt = name; button.append(image);
      button.addEventListener('click', () => {
        const move = pendingPromotion; pendingPromotion = null; $('promotionDialog').close();
        submitMove(move.from, move.to, type.toLowerCase());
      }); choices.append(button);
    }
    $('promotionDialog').showModal(); return;
  }
  submitMove(from, to);
}
function activateSquare(square) {
  if (!playable()) return;
  if (selected && legal(selected, square)) { attemptMove(selected, square); return; }
  selected = owned(square) && selected !== square ? square : null; decorateBoard();
}
function cancelDrag() {
  if (!pointer) return;
  pointer.ghost?.remove();
  board.querySelector('.drag-origin')?.classList.remove('drag-origin');
  pointer = null;
}
board.addEventListener('pointerdown', event => {
  if (!playable() || !event.isPrimary || event.button !== 0) return;
  const cell = event.target.closest('[data-square]'); if (!cell) return;
  pointer = { id: event.pointerId, square: cell.dataset.square, x: event.clientX, y: event.clientY, dragged: false };
  board.setPointerCapture(event.pointerId);
});
board.addEventListener('pointermove', event => {
  if (!pointer || pointer.id !== event.pointerId || !owned(pointer.square)) return;
  if (!pointer.dragged && Math.hypot(event.clientX - pointer.x, event.clientY - pointer.y) > 6) {
    pointer.dragged = true; selected = pointer.square; decorateBoard();
    const cell = board.querySelector(`[data-square="${pointer.square}"]`); cell.classList.add('drag-origin');
    pointer.ghost = cell.querySelector('img').cloneNode(); pointer.ghost.className = 'drag-ghost';
    const size = cell.getBoundingClientRect().width; pointer.ghost.style.width = size + 'px'; pointer.ghost.style.height = size + 'px';
    document.body.append(pointer.ghost);
  }
  if (pointer.ghost) { pointer.ghost.style.left = event.clientX + 'px'; pointer.ghost.style.top = event.clientY + 'px'; }
});
board.addEventListener('pointerup', event => {
  if (!pointer || pointer.id !== event.pointerId) return;
  const current = pointer;
  const target = document.elementFromPoint(event.clientX, event.clientY)?.closest('#board [data-square]')?.dataset.square;
  cancelDrag();
  if (board.hasPointerCapture(event.pointerId)) board.releasePointerCapture(event.pointerId);
  if (current.dragged) {
    if (target && legal(current.square, target)) attemptMove(current.square, target);
    else { selected = current.square; decorateBoard(); }
  } else if (target) activateSquare(target);
});
board.addEventListener('pointercancel', cancelDrag);
board.addEventListener('lostpointercapture', cancelDrag);
// Keyboard and assistive-technology clicks have no preceding pointer gesture.
board.addEventListener('click', event => { if (event.detail === 0) { const sq = event.target.closest('[data-square]')?.dataset.square; if (sq) activateSquare(sq); } });
board.addEventListener('keydown', event => {
  const cell = event.target.closest('[data-square]');
  const steps = { ArrowLeft: -1, ArrowRight: 1, ArrowUp: -8, ArrowDown: 8 };
  if (cell && event.key in steps) {
    event.preventDefault(); const cells = [...board.children], index = cells.indexOf(cell);
    cells[Math.min(63, Math.max(0, index + steps[event.key]))].focus();
  }
});
function flip() { cancelDrag(); orientation = orientation === 'white' ? 'black' : 'white'; renderBoard(); }
$('flipBoard').addEventListener('click', flip);
$('newGame').addEventListener('click', () => { if (!busy) $('newGameDialog').showModal(); });
document.querySelectorAll('[data-side]').forEach(button => button.addEventListener('click', () => startGame(button.dataset.side)));
function cancelPromotion() { pendingPromotion = null; $('promotionDialog').close(); decorateBoard(); }
$('cancelPromotion').addEventListener('click', cancelPromotion);
$('promotionDialog').addEventListener('cancel', () => { pendingPromotion = null; decorateBoard(); });
$('retry').addEventListener('click', async () => {
  if (busy) return; clearError(); clearAnalysis(); setBusy(true);
  try { await sync(); await engineMove(); } catch (error) { connected = false; showError(error); } finally { setBusy(false); }
});
document.addEventListener('keydown', event => {
  if (event.key.toLowerCase() === 'f' && !event.ctrlKey && !event.metaKey && !event.altKey && !document.querySelector('dialog[open]')) flip();
  if (event.key === 'Escape') { cancelDrag(); selected = null; decorateBoard(); }
});
renderBoard(); renderStatus();

$('showAnalysis').addEventListener('change', event => {
  analysisEnabled = event.target.checked;
  clearAnalysis();
  if (analysisEnabled) void loadAnalysis();
});
$('refreshAnalysis').addEventListener('click', () => { void loadAnalysis(); });
renderAnalysis();
