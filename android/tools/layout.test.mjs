// node --test android/tools/layout.test.mjs
// the page tests need a real layout engine: FIREFOX=/path/to/firefox node --test android/tools/layout.test.mjs
import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import { layoutCss, parseLayout } from '../blocker/franken-layout.js';
import { openGecko } from './gecko.mjs';

const recipe = { origin: 'https://campus.example', action: 'move-before', target: '#timetable', before: '#news' };

test('a shared layout is accepted as plain data and nothing else', () => {
    assert.deepEqual(parseLayout(recipe), recipe);
    assert.equal(parseLayout({ ...recipe, origin: 'https://campus.example:8443' }).origin, 'https://campus.example:8443');
    for (const bad of [
        null, [], 'move-before', { ...recipe, session: 'x' }, { ...recipe, target: undefined }, { ...recipe, action: 'script' },
        { ...recipe, origin: 'http://campus.example' }, { ...recipe, origin: 'https://campus.example/day' },
        { ...recipe, origin: 'https://user:pass@campus.example' }, { ...recipe, origin: 'https://campus.example")' },
        { ...recipe, target: 'section' }, { ...recipe, target: '#a, body' }, { ...recipe, target: '#a) { } body {' },
        { ...recipe, target: '#news' }, { ...recipe, before: ['#news'] },
    ]) { assert.throws(() => parseLayout(bad), TypeError, JSON.stringify(bad)); }
});

const FIREFOX = process.env.FIREFOX;
const inGecko = (name, fn) => test(name, { skip: !FIREFOX && 'set FIREFOX to run', timeout: 60_000 }, fn);

const news = '<section id="news">News</section>';
const timetable = '<section id="timetable"><input value="Monday"></section>';
const main = (inner, css = '') => `<!doctype html><style>${css}</style><main><header>Campus</header>${inner}<footer>End</footer></main>`;
const both = news + timetable;
// pages the layout has to work on
const works = {
    '/block': main(both),
    '/flex': main(both, 'main { display: flex; flex-direction: column; gap: 8px }'),
    '/row': main(both, 'main { display: flex }'),
    '/grid': main(both, 'main { display: grid; gap: 8px }'),
    '/nested': main(`<div><p>Today</p>${both}</div>`),
    '/important': main(both, 'main > section { order: 0 !important }'),
};
const journey = main(`${news}<section id="timetable"><button onclick="window.clicks = (window.clicks ?? 0) + 1">Room</button></section><p><a href="#end">End</a></p>`);
// and pages it has to leave alone, by the reason given
const refuses = {
    '/missing': ['missing', main(news)],
    '/hidden': ['missing', main(both, '#timetable { display: none }')],
    '/twice': ['ambiguous', main(both + timetable)],
    '/apart': ['different-parents', main(`${news}<div>${timetable}</div>`)],
    '/already': ['before', main(timetable + news)],
    '/ordered': ['unsupported', main(both, 'main { display: flex; flex-direction: column } footer { order: -1 }')],
    '/floats': ['unsupported', main(both, 'section { float: left; clear: both }')],
    '/loose-text': ['unsupported', main(`${both} loose text`)],
    '/placed': ['no-effect', main(both, 'main { display: grid } #news { grid-row: 2 } #timetable { grid-row: 3 }')],
};
// what a site can do to its own page after the panel has moved
const changes = {
    'adds a banner between the panels': `document.querySelector('#timetable').before(document.createElement('aside'))`,
    'adds an item above both': `document.querySelector('#news').before(document.createElement('aside'))`,
    'replaces the timetable': `document.querySelector('#timetable').outerHTML = ${JSON.stringify(timetable)}`,
    'replaces the news': `document.querySelector('#news').outerHTML = ${JSON.stringify(news)}`,
    'takes the timetable away and brings it back': `(p => { const n = p.nextSibling; p.remove(); n.before(p); })(document.querySelector('#timetable'))`,
    'moves the footer to the top': `document.querySelector('main').prepend(document.querySelector('footer'))`,
    'redraws everything': `document.querySelector('main').innerHTML = document.querySelector('main').innerHTML`,
    'goes to another view': `history.pushState(null, '', '/next')`,
};

let gecko, layout;
before(async () => {
    if (!FIREFOX) { return; }
    const pages = { ...works, '/journey': journey, ...Object.fromEntries(Object.entries(refuses).map(([path, [, html]]) => [path, html])) };
    gecko = await openGecko(FIREFOX, pages);
    layout = parseLayout({ ...recipe, origin: gecko.origin() });
});
after(() => gecko?.close());

const open = path => gecko.open(gecko.origin() + path);
const apply = async () => (await gecko.extension('applyLayout', layout)).value;
const reset = () => gecko.extension('resetLayout', layout);
const status = async () => (await gecko.extension('checkLayout', layout)).value.status;
const html = () => gecko.run('document.documentElement.outerHTML');
const boxes = () => gecko.run(`[...document.querySelectorAll('main, main *')].map(e => {
    const r = e.getBoundingClientRect(); return [e.id || e.localName, r.x, r.y, r.width, r.height]; })`);

inGecko('the panel shows first, the page is untouched and undo is exact', async () => {
    for (const path of Object.keys(works)) {
        await open(path);
        await gecko.run(`(i => { i.value = 'Tuesday'; i.focus(); })(document.querySelector('input'))`);
        const [source, places] = [await html(), await boxes()];
        assert.equal(await apply(), 'applied', path);
        assert.equal(await status(), 'before', path);
        assert.equal(await html(), source, path);
        assert.deepEqual(await gecko.run(`[document.activeElement.localName, document.querySelector('input').value]`), ['input', 'Tuesday'], path);
        await reset();
        assert.deepEqual(await boxes(), places, path);
    }
});

inGecko('a page it can\'t handle is left exactly as it was', async () => {
    for (const [path, [reason]] of Object.entries(refuses)) {
        await open(path);
        const places = await boxes();
        assert.equal(await apply(), reason, path);
        assert.deepEqual(await boxes(), places, path);
    }
});

inGecko('the panel stays first while the site changes its page', async () => {
    for (const [what, code] of Object.entries(changes)) {
        await open('/block');
        await gecko.run(`void (${code})`);
        const untouched = await boxes();
        await open('/block');
        assert.equal(await apply(), 'applied');
        await gecko.run(`void (${code})`);
        assert.equal(await status(), 'before', what);
        await reset();
        assert.deepEqual(await boxes(), untouched, what);
    }
});

inGecko('gecko keeps the stylesheet to its own origin and document', async () => {
    const css = { code: layoutCss(layout, true), cssOrigin: 'user' };
    const first = () => gecko.run(`document.querySelector('#timetable').getBoundingClientRect().top < document.querySelector('#news').getBoundingClientRect().top`);
    await open('/block');
    await gecko.extension('insertCSS', css);
    assert.equal(await first(), true);
    // the same stylesheet landing on the wrong page, as after a redirect
    for (const [from, sheet] of [
        [gecko.origin('other.example'), css],
        [gecko.origin(), { ...css, code: layoutCss({ ...layout, origin: 'https://campus.example' }, true) }],
    ]) {
        await gecko.open(from + '/block');
        await gecko.extension('insertCSS', sheet);
        assert.equal(await first(), false, sheet.code);
    }
    assert.equal((await gecko.extension('checkLayout', { ...layout, origin: gecko.origin('other.example') })).value.status, 'wrong-origin');
    await open('/block');
    assert.equal(await first(), false);
});

inGecko('a person can move a section and undo it by touch or keyboard', async () => {
    const until = expression => gecko.run(`new Promise((done, failed) => { const end = Date.now() + 5000; (function check() {
        if (${expression}) { done(true); } else if (Date.now() > end) { failed(new Error(${JSON.stringify(expression)})); } else { setTimeout(check, 20); } })(); })`);
    const y = id => `document.querySelector('${id}').getBoundingClientRect().top`;
    const [moved, back] = [`${y('#timetable')} < ${y('#news')}`, `${y('#timetable')} > ${y('#news')}`];
    // the bar is the only thing added next to head and body
    const bar = shown => `(document.documentElement.children.length === 3) === ${shown}`;
    await open('/journey');
    const source = await html();
    await gecko.extension('startMove');
    await until(bar(true));
    const [x, top] = await gecko.run(`(r => [r.x + r.width / 2, r.y + r.height / 2])(document.querySelector('#timetable').getBoundingClientRect())`);
    await gecko.tap(x, top);
    await until(moved);
    // undo has the focus once something has moved
    await until('document.activeElement.popover === "manual"');
    await gecko.press('\uE007');
    await until(back);
    await gecko.run(`document.querySelector('#timetable button').focus()`);
    await gecko.press('\uE007');
    await until(moved);
    assert.equal(await gecko.run('window.clicks ?? 0'), 0, 'picking must not press the page\'s own button');
    await until('document.activeElement.popover === "manual"');
    await gecko.press('\uE00C');
    await until(bar(false));
    assert.equal(await html(), source);
    // with the section still moved, the page works and tab reaches everything
    assert.equal(await gecko.run(moved), true);
    await gecko.run(`document.querySelector('#timetable button').focus()`);
    await gecko.press('\uE007');
    await until('window.clicks === 1');
    await gecko.press('\uE004');
    await until('document.activeElement.localName === "a"');
});
