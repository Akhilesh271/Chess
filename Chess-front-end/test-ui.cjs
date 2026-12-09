// State/interaction regression tests. The small DOM stand-in does not test visual layout.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');
class Element {
  constructor() {
    this.children = []; this.dataset = {}; this.style = {}; this.attributes = {};
    this.events = {}; this.hidden = false; this.className = ''; this.textContent = '';
    this.classList = { toggle() {}, add() {}, remove() {} };
  }
  append(...items) { this.children.push(...items); }
  replaceChildren(...items) { this.children = [...items]; }
  setAttribute(k,v) { this.attributes[k] = v; }
  addEventListener(name, fn) { this.events[name] = fn; }
  querySelector() { return null; }
  showModal() { this.open = true; }
  close() { this.open = false; }
}
function setup() {
  const elements = new Map();
  const get = id => { if (!elements.has(id)) elements.set(id, new Element()); return elements.get(id); };
  const document = {
    getElementById: get, createElement: () => new Element(), createTextNode: text => ({textContent:text}),
    querySelector: s => s === '.status-panel' ? get('panel') : null,
    querySelectorAll: () => [], addEventListener() {}
  };
  const calls = [];
  let serverState;
  const context = vm.createContext({ document, window: {}, location: {origin:'http://test', protocol:'http:'},
    fetch: async (url, options) => {
      calls.push({url, options});
      serverState ||= JSON.parse(vm.runInContext('JSON.stringify(game)', context));
      if (url.endsWith('/move')) {
        const move = JSON.parse(options.body);
        const square = p => 'abcdefgh'[p.y] + (p.x + 1);
        const from = square(move.from), to = square(move.to);
        (serverState.history ||= []).push({colour:'white',san:'e4',from,to});
        serverState.pieces[to] = serverState.pieces[from]; delete serverState.pieces[from];
        serverState.turn = 'black'; serverState.legalMoves = {e7:['e5']};
      }
      if (url.endsWith('/aiMove')) {
        (serverState.history ||= []).push({colour:'black',san:'e5',from:'e7',to:'e5'});
        serverState.pieces.e5 = serverState.pieces.e7; delete serverState.pieces.e7;
        serverState.turn = 'white'; serverState.legalMoves = {g1:['f3']};
      }
      if (url.endsWith('/state')) return {ok:true,json:async () => JSON.parse(JSON.stringify(serverState))};
      return {ok:true};
    }
  });
  vm.runInContext(fs.readFileSync(path.join(__dirname,'script.js'),'utf8'), context);
  return { context, get, calls, run: code => vm.runInContext(code, context) };
}
test('selects only legal destinations, locks duplicate moves, serializes AI reply', async () => {
  const t = setup();
  t.run(`started=true; game.legalMoves={e2:['e3','e4']}; activateSquare('e2')`);
  assert.equal(t.run('selected'), 'e2');
  assert.equal(t.run("legal('e2','e5')"), false);
  const first = t.run("submitMove('e2','e4')");
  await t.run("submitMove('e2','e4')");
  assert.equal(t.calls.filter(c=>c.url.endsWith('/move')).length, 1);
  await first;
  assert.equal(t.run('busy'), false);
  assert.deepEqual(t.calls.map(c => c.url.split('/').pop()), ['move','state','aiMove','state']);
  assert.equal(t.run('journal.length'),2);
  assert.equal(t.run('game.turn'),'white');
});
test('blocks input during the engine turn and after checkmate', () => {
  const t=setup(); t.run("started=true; game.turn='black'; activateSquare('e2')");
  assert.equal(t.run('selected'),null);
  t.run("game.turn='white'; game.status='CHECKMATE'; renderStatus()");
  assert.equal(t.run('playable()'),false);
  assert.match(t.get('statusDetail').textContent,/Checkmate. Black wins/);
});
test('reports stalemate as a draw and never as your turn', () => {
  const t=setup(); t.run("started=true; game.status='STALEMATE'; renderStatus()");
  assert.match(t.get('statusDetail').textContent,/draw/);
  assert.equal(t.run('playable()'),false);
});
test('promotion waits for a choice and cancellation restores input', () => {
  const t=setup();
  t.run("started=true; game.pieces={a7:'wP'}; game.legalMoves={a7:['a8']}; attemptMove('a7','a8')");
  assert.equal(t.get('promotionDialog').open,true);
  assert.equal(t.get('promotionChoices').children.length,4);
  assert.equal(t.run('playable()'),false);
  assert.equal(t.calls.length,0);
  t.run('cancelPromotion()');
  assert.equal(t.run('playable()'),true);
});
test('flipping changes orientation without changing position', () => {
  const t=setup(); const before=t.run('JSON.stringify(game.pieces)');
  t.run('flip()'); assert.equal(t.run('orientation'),'black');
  assert.equal(t.get('board').children[0].dataset.square,'h1');
  assert.equal(t.run('JSON.stringify(game.pieces)'),before);
});
test('connection loss prevents further moves until a confirmed state', () => {
  const t=setup(); t.run('started=true; connected=false; renderStatus()');
  assert.equal(t.run('playable()'),false);
  assert.match(t.get('status').textContent,/Connection interrupted/);
});

test('formats evaluation in pawns and uses White perspective for mate', () => {
  const t=setup();
  assert.equal(t.run('scoreText({centipawns:125,mate:null})'), '+1.25');
  assert.equal(t.run('scoreText({centipawns:-80,mate:null})'), '-0.80');
  assert.equal(t.run('scoreText({centipawns:null,mate:-2})'), '−M2');
});
test('analysis toggle is hidden by default and does not send a search request', () => {
  const t=setup();
  assert.equal(t.get('analysisPanel').hidden,true);
  assert.equal(t.calls.length,0);
});
test('renders ranked continuations with a position label', () => {
  const t=setup();
  t.run(`analysisEnabled=true; analysisContext='engine'; analysisData={depth:4,turn:'black',evaluation:{centipawns:-30,mate:null},lines:[
    {moves:['e7e5','g1f3','b8c6','f1b5'],san:['e5','Nf3','Nc6','Bb5'],evaluation:{centipawns:-30,mate:null}},
    {moves:['c7c5','g1f3'],san:['c5','Nf3'],evaluation:{centipawns:10,mate:null}},
    {moves:['e7e6','d2d4'],san:['e6','d4'],evaluation:{centipawns:20,mate:null}}
  ]}; renderAnalysis()`);
  assert.equal(t.get('analysisPanel').hidden,false);
  assert.equal(t.get('analysisLines').children.length,3);
  assert.equal(t.get('analysisLines').children[0].children[2].textContent, 'e5 Nf3 Nc6 Bb5');
  assert.equal(t.get('evaluation').textContent,'-0.30');
  assert.match(t.get('analysisContext').textContent,/Last engine search · Black to move/);
});
test('ignores an analysis response if the position changes or the toggle is disabled', async () => {
  const t=setup(); let resolve;
  t.context.fetch = () => new Promise(r => { resolve=r; });
  t.run('started=true; analysisEnabled=true');
  const pending=t.run('loadAnalysis()');
  t.run('analysisEnabled=false; clearAnalysis()');
  resolve({ok:true,json:async()=>({depth:4,turn:'white',evaluation:{centipawns:0,mate:null},lines:[]})});
  await pending;
  assert.equal(t.run('analysisData'),null);
  assert.equal(t.get('analysisPanel').hidden,true);
});

test('move journal uses server SAN and keeps the last-move highlight coordinates', async () => {
  const t=setup();
  t.context.fetch=async () => ({ok:true,json:async () => ({pieces:{g7:'wQ',h8:'bK',f6:'wK'},legalMoves:{},turn:'black',status:'CHECKMATE',inCheck:true,
    history:[{colour:'white',san:'Qg7#',from:'g6',to:'g7'}]})});
  await t.run('sync()');
  assert.equal(t.get('moveList').children[0].children[1].textContent,'Qg7#');
  assert.equal(t.run('JSON.stringify(lastMove)'), '["g6","g7"]');
});
