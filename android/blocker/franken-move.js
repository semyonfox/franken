// "Move a section up". tap a section and it goes above the one before it straight away, with undo in a bar.
// injected into the top document on demand, franken-layout.js does the moving
(() => {
    // asked for again on the same page: bring the bar back, with whatever is still moved
    if (globalThis.frankenMove) { return globalThis.frankenMove(); }

    const START = 'Tap a section to move it up';
    let shown = null;
    let picking = false;

    const usable = el => /^[A-Za-z][\w-]{0,63}$/.test(el.id) && el.getBoundingClientRect().height > 0;
    // the nearest section above el that a layout can name
    const above = el => {
        for (let e = el.previousElementSibling; e; e = e.previousElementSibling) { if (usable(e)) { return e; } }
        return null;
    };
    const show = async (target, before) => {
        const layout = target && { origin: location.origin, action: 'move-before', target: `#${target.id}`, before: `#${before.id}` };
        const status = await browser.runtime.sendMessage({ channel: 'franken-move', msg: { from: shown, to: layout } }).catch(() => 'failed');
        if (!layout || status === 'applied') { shown = layout; }
        return !layout || status === 'applied';
    };

    const make = (name, css, text = '') => {
        const el = document.createElement(name);
        // set from script, so a page's content policy can't drop it
        el.style.cssText = css;
        el.textContent = text;
        return el;
    };
    const host = make('div', 'all: initial; position: fixed; inset: auto 0 0; width: auto; margin: 0; border: 0; padding: 0; background: none; z-index: 2147483647; color-scheme: light dark');
    host.popover = 'manual';
    const bar = make('div', 'display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin: 8px; padding: 8px 8px 8px 16px; border-radius: 22px; font: 16px/1.4 sans-serif; color: light-dark(#1c1c1c, #e4e4e0); background: light-dark(#fff, #242724); box-shadow: 0 2px 12px #0006');
    bar.setAttribute('role', 'region');
    bar.setAttribute('aria-label', 'Move a section');
    const text = make('span', 'flex: 1 1 11em');
    text.setAttribute('role', 'status');
    const button = (label, run) => {
        const el = make('button', 'all: revert; min-width: 48px; min-height: 48px; padding: 0 14px; border: 0; border-radius: 14px; font: inherit; color: light-dark(#14593a, #8fe0b6); background: light-dark(#e3f1e9, #2d3a33)', label);
        el.addEventListener('click', run);
        return el;
    };
    const say = message => {
        text.textContent = message;
        higher.hidden = undo.hidden = !shown;
        higher.style.display = undo.style.display = shown ? '' : 'none';
        picking = !shown;
    };
    const find = selector => document.querySelector(selector);

    const higher = button('Move higher', async () => {
        const target = find(shown.target);
        const before = target && find(shown.before) && above(find(shown.before));
        say(before && await show(target, before) ? 'Moved up' : 'It can\'t go any higher');
        find(shown.target)?.scrollIntoView({ block: 'center' });
    });
    const undo = button('Undo', async () => {
        await show(null);
        say(START);
        done.focus();
    });
    const done = button('Done', () => close());

    const pick = async tapped => {
        // the smallest section around the tap that can move
        for (let el = tapped; el; el = el.parentElement) {
            const before = usable(el) && above(el);
            if (before && await show(el, before)) {
                el.scrollIntoView({ block: 'center' });
                say('Moved up until this page reloads');
                return undo.focus();
            }
        }
        say('That part can\'t be moved. Try another');
    };

    // enter on a link or button arrives as a click as well, so this works from a keyboard
    const onClick = e => {
        if (e.composedPath().includes(host)) { return; }
        if (!picking) { return; }
        e.preventDefault();
        e.stopImmediatePropagation();
        picking = false;
        pick(e.target);
    };
    const onKey = e => { if (e.key === 'Escape') { e.stopImmediatePropagation(); close(); } };
    let back = null;
    const close = () => {
        removeEventListener('click', onClick, true);
        removeEventListener('keydown', onKey, true);
        host.remove();
        picking = false;
        back?.focus();
    };

    bar.append(text, higher, undo, done);
    host.attachShadow({ mode: 'closed' }).append(bar);
    globalThis.frankenMove = () => {
        if (host.isConnected) { return; }
        back = document.activeElement;
        document.documentElement.append(host);
        host.showPopover();
        addEventListener('click', onClick, true);
        addEventListener('keydown', onKey, true);
        say(shown ? 'This section is moved up' : START);
        done.focus();
    };
    globalThis.frankenMove();
})();
