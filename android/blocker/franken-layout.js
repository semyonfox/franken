// shows one panel of a site before another, as a user stylesheet. the page's own nodes are never moved, so a site can
// redraw itself without losing the choice, and undo is taking the stylesheet away

const FIELDS = 'action,before,origin,target';
// ids only. they go into a stylesheet, so nothing that could close a selector or a rule
const PANEL = /^#[A-Za-z][\w-]{0,63}$/;
// URL lets quotes and brackets through in a host, and this goes into a stylesheet too
const ORIGIN = /^https:\/\/[a-z\d.-]+(:\d+)?$/;

// a layout is plain data that people can share, so check every field before any of it reaches a page
export const parseLayout = value => {
    if (Object.keys(value ?? {}).sort().join() !== FIELDS) { throw new TypeError(`a layout has exactly ${FIELDS}`); }
    const { origin, action, target, before } = value;
    if (action !== 'move-before') { throw new TypeError('unknown layout action'); }
    if (typeof origin !== 'string' || !ORIGIN.test(origin) || !URL.canParse(origin) || new URL(origin).origin !== origin) {
        throw new TypeError('origin must be a bare https origin');
    }
    for (const id of [target, before]) {
        if (typeof id !== 'string' || !PANEL.test(id)) { throw new TypeError('panels are picked by id'); }
    }
    if (target === before) { throw new TypeError('a panel can\'t go before itself'); }
    return Object.freeze({ origin, action, target, before });
};

// @-moz-document only works in user and browser stylesheets. it has gecko check the origin, so a tab that navigates
// halfway through can't get another site's layout
export const layoutCss = ({ origin, target, before }, stack) => {
    const parent = `:has(> ${target}):has(> ${before}):not(:has(> ${target} ~ ${target})):not(:has(> ${before} ~ ${before}))`;
    return `@-moz-document url-prefix("${origin}/") {
${stack ? `${parent} { display: flex !important; flex-direction: column !important; }\n` : ''}\
${parent} > ${before}, ${parent} > ${before} ~ * { order: 1 !important; }
${parent} > ${before} ~ ${target} { order: 0 !important; }
}`;
};

// runs in the page, so it can't use anything outside itself
const look = ({ origin, target, before }) => {
    if (!location.href.startsWith(origin + '/')) { return { status: 'wrong-origin' }; }
    const targets = document.querySelectorAll(target);
    const anchors = document.querySelectorAll(before);
    if (targets.length > 1 || anchors.length > 1) { return { status: 'ambiguous' }; }
    const [t, b] = [targets[0]?.getBoundingClientRect(), anchors[0]?.getBoundingClientRect()];
    if (!t?.height || !b?.height) { return { status: 'missing' }; }
    const parent = targets[0].parentElement;
    if (parent !== anchors[0].parentElement) { return { status: 'different-parents' }; }
    const rtl = getComputedStyle(parent).direction === 'rtl';
    // half a pixel of slack for rounding
    if (t.bottom <= b.top + 0.5 || (t.top < b.bottom && (rtl ? t.left >= b.right - 0.5 : t.right <= b.left + 0.5))) {
        return { status: 'before' };
    }
    const kids = [...parent.children].map(e => getComputedStyle(e)).filter(s => s.display !== 'none');
    // the site already uses order here, ours would undo its own
    if (kids.some(s => s.order !== '0')) { return { status: 'unsupported' }; }
    const { display } = getComputedStyle(parent);
    if (/flex|grid/.test(display)) { return { status: 'after', stack: false }; }
    // order needs a flex column. only plain stacked blocks look the same in one
    const plain = /^(block|flow-root)$/.test(display) &&
        kids.every(s => s.float === 'none' && !/^(inline|table-|contents)/.test(s.display)) &&
        ![...parent.childNodes].some(n => n.nodeType === Node.TEXT_NODE && n.data.trim());
    return plain ? { status: 'after', stack: true } : { status: 'unsupported' };
};

export const checkLayout = async (tabId, layout) =>
    (await browser.tabs.executeScript(tabId, { code: `(${look})(${JSON.stringify(layout)})` }))[0];

const sheet = (layout, stack) => ({ code: layoutCss(layout, stack), cssOrigin: 'user' });

// 'applied' means the panel was seen in its new place. anything else leaves the page as it was
export const applyLayout = async (tabId, layout) => {
    const { status, stack } = await checkLayout(tabId, layout);
    if (status !== 'after') { return status; }
    await browser.tabs.insertCSS(tabId, sheet(layout, stack));
    if ((await checkLayout(tabId, layout)).status === 'before') { return 'applied'; }
    await browser.tabs.removeCSS(tabId, sheet(layout, stack));
    return 'no-effect';
};

// removing a stylesheet that isn't there does nothing, so there is no state to keep
export const resetLayout = (tabId, layout) =>
    Promise.all([true, false].map(stack => browser.tabs.removeCSS(tabId, sheet(layout, stack))));

export const startMove = tabId => browser.tabs.executeScript(tabId, { file: '/js/franken-move.js' });

// a message from franken-move.js swaps the layout its page shows. tab is the sender's own, so changing tabs in the
// middle can't send it to another page
export const onMoveMessage = async ({ from, to }, { tab }) => {
    const [old, next] = [from, to].map(l => l && parseLayout(l));
    if (old) { await resetLayout(tab.id, old); }
    if (!next) { return 'reset'; }
    const status = await applyLayout(tab.id, next);
    if (old && status !== 'applied') { await applyLayout(tab.id, old); }
    return status;
};
