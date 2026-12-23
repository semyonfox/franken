// a copy of the page that opens without a connection: one html file with its images, styles and fonts inside and no
// scripts. runs in the page as a content script, so its requests use the tab's own cookies and mostly come from the
// cache. the last expression is what executeScript returns
(async () => {
    // before base64, gecko opens a copy of up to 32 MB in all
    const LIMIT = 18 * 1024 * 1024;
    const FILE_LIMIT = 6 * 1024 * 1024;
    const deadline = Date.now() + 25_000;
    const live = document.documentElement;
    if (document.contentType !== 'text/html' && document.contentType !== 'application/xhtml+xml') { return { error: 'not a web page' }; }

    // wikipedia's folded sections and the like can't be opened again without scripts
    for (const e of document.querySelectorAll('[hidden="until-found"]')) { e.removeAttribute('hidden'); }

    let used = 0;
    let missing = 0;
    let running = 0;
    const queue = [];
    const slot = async fn => {
        if (running >= 8) { await new Promise(go => queue.push(go)); }
        running++;
        try { return await fn(); } finally { running--; queue.shift()?.(); }
    };
    const get = url => slot(async () => {
        const left = deadline - Date.now();
        if (left <= 0) { throw new Error('out of time'); }
        const r = await fetch(url, { cache: 'force-cache', credentials: 'include', signal: AbortSignal.timeout(Math.min(left, 10_000)) });
        if (r.ok === false) { throw new Error(`${r.status}`); }
        return r;
    });

    const files = new Map();
    const asData = url => {
        if (/^data:/i.test(url)) { return Promise.resolve(url); }
        if (/^(https?|blob):/i.test(url) === false) { return Promise.resolve(''); }
        const key = url.split('#')[0];
        if (files.has(key) === false) {
            files.set(key, get(key).then(r => r.blob()).then(blob => {
                if (blob.size > FILE_LIMIT || used + blob.size > LIMIT) { throw new Error('too big'); }
                used += blob.size;
                return new Promise((done, fail) => {
                    const reader = new FileReader();
                    reader.onload = () => done(reader.result);
                    reader.onerror = () => fail(reader.error);
                    reader.readAsDataURL(blob);
                });
            }).catch(() => { missing++; return ''; }));
        }
        return files.get(key);
    };
    const absolute = (url, base) => { try { return new URL(url, base).href; } catch { return ''; } };
    const replaceAll = async (text, re, fn) => {
        const found = [...text.matchAll(re)];
        const parts = await Promise.all(found.map(m => fn(m)));
        let out = '';
        let at = 0;
        found.forEach((m, i) => { out += text.slice(at, m.index) + parts[i]; at = m.index + m[0].length; });
        return out + text.slice(at);
    };

    const IMPORT = /@import\s+(?:url\(\s*)?(["']?)([^"')\s;]+)\1\s*\)?([^;]*);/gi;
    const URLS = /url\(\s*(?:"([^"]*)"|'([^']*)'|([^)"'\s]*))\s*\)/gi;
    const css = async (text, base, depth = 0) => {
        const whole = await replaceAll(text.replace(/\/\*[^]*?\*\//g, ''), IMPORT, async m => {
            const url = absolute(m[2], base);
            if (url === '' || depth > 4) { return ''; }
            const inner = await sheet(url, depth + 1);
            const media = m[3].trim();
            return media && /layer|supports/i.test(media) === false ? `@media ${media} {${inner}}` : inner;
        });
        return replaceAll(whole, URLS, async m => {
            const url = m[1] ?? m[2] ?? m[3] ?? '';
            if (url === '' || url.startsWith('#')) { return m[0]; }
            return `url("${(await asData(absolute(url, base))).replace(/"/g, '%22')}")`;
        });
    };
    const sheet = async (url, depth = 0) => {
        try {
            const r = await get(url);
            return await css(await r.text(), r.url || url, depth);
        } catch { missing++; return ''; }
    };

    // same order in both, as long as nothing is taken out before every element has been looked at
    const copy = live.cloneNode(true);
    const from = [live, ...live.querySelectorAll('*')];
    const to = [copy, ...copy.querySelectorAll('*')];
    const jobs = [];
    const drop = [];
    // everything inside an element that's dropped, and that element's copy
    const gone = new Map();
    const style = (el, text, media) => {
        const s = document.createElement('style');
        if (media) { s.media = media; }
        // the only thing that could end the style early
        s.textContent = text.replace(/<\/style/gi, '<\\/style');
        el.replaceWith(s);
    };
    from.forEach((el, i) => {
        const c = to[i];
        const name = el.localName;
        const inside = gone.get(el.parentElement);
        if (inside) {
            gone.set(el, inside);
            // a style counts for the whole page wherever it is, wikipedia has some in hidden notes
            if (name !== 'style' && !(name === 'link' && el.sheet)) { return; }
            inside.before(c);
        }
        for (const a of [...c.attributes]) {
            if (/^on/i.test(a.name) || /^\s*javascript:/i.test(a.value)) { c.removeAttribute(a.name); }
        }
        if (/^(script|noscript|template|iframe|frame|object|embed|base|audio|source|track|dialog)$/.test(name) && !(name === 'dialog' && el.open)) { drop.push(c); gone.set(el, c); return; }
        if (name === 'meta') {
            if (c.httpEquiv || /charset/i.test(c.outerHTML)) { drop.push(c); }
            return;
        }
        if (name === 'link') {
            if (el.relList.contains('stylesheet') && el.sheet && el.disabled === false) {
                jobs.push(sheet(el.href).then(text => style(c, text, el.media)));
            } else { drop.push(c); }
            return;
        }
        if (name === 'style') {
            // what scripts added is only in the sheet and not in the text
            let text = el.textContent;
            try { text = [...el.sheet.cssRules].map(r => r.cssText).join('\n') || text; } catch { }
            jobs.push(css(text, document.baseURI).then(t => style(c, t, el.media)));
            return;
        }
        // ads ublock hid, closed menus. nothing can show them again. a hidden set of icons is still drawn from elsewhere
        if (el !== live && el.closest('head') === null && el.closest('details') === null && getComputedStyle(el).display === 'none' && el.querySelector('symbol') === null) {
            drop.push(c);
            gone.set(el, c);
            return;
        }
        if (name === 'img') {
            const src = el.currentSrc || el.src;
            for (const a of ['srcset', 'sizes', 'loading', 'crossorigin', 'integrity']) { c.removeAttribute(a); }
            c.removeAttribute('src');
            if (src) { jobs.push(asData(src).then(d => { if (d) { c.setAttribute('src', d); } })); }
        } else if (name === 'image' && el.href?.baseVal) {
            jobs.push(asData(absolute(el.href.baseVal, document.baseURI)).then(d => c.setAttribute('href', d)));
        } else if (name === 'canvas') {
            const img = document.createElement('img');
            for (const a of c.attributes) { img.setAttribute(a.name, a.value); }
            try { img.src = el.toDataURL(); } catch { }
            c.replaceWith(img);
        } else if (name === 'video') {
            for (const a of ['src', 'autoplay', 'preload']) { c.removeAttribute(a); }
            if (el.poster) { jobs.push(asData(el.poster).then(d => c.setAttribute('poster', d))); }
        } else if (name === 'a' || name === 'area') {
            const href = el.getAttribute('href');
            if (href && href.startsWith('#') === false && c.hasAttribute('href')) { c.setAttribute('href', absolute(href, document.baseURI)); }
        } else if (name === 'input' || name === 'textarea' || name === 'select' || name === 'button') {
            // nothing typed is kept, it could be a password or a card number
            c.setAttribute('disabled', '');
        }
        const inline = c.getAttribute('style');
        if (inline && /url\(/i.test(inline)) {
            jobs.push(css(inline, document.baseURI).then(t => c.setAttribute('style', t)));
        }
    });
    await Promise.all(jobs);
    for (const c of drop) { c.remove(); }

    const text = document.adoptedStyleSheets.map(s => { try { return [...s.cssRules].map(r => r.cssText).join('\n'); } catch { return ''; } }).join('\n');
    const head = copy.querySelector('head') ?? copy.insertBefore(document.createElement('head'), copy.firstChild);
    if (text) {
        const s = document.createElement('style');
        s.textContent = (await css(text, document.baseURI)).replace(/<\/style/gi, '<\\/style');
        head.append(s);
    }
    const csp = document.createElement('meta');
    csp.setAttribute('http-equiv', 'Content-Security-Policy');
    csp.setAttribute('content', "default-src 'none'; img-src data:; font-src data:; style-src 'unsafe-inline' data:; form-action 'none'; base-uri 'none'");
    const charset = document.createElement('meta');
    charset.setAttribute('charset', 'utf-8');
    head.prepend(charset, csp);
    const doctype = document.compatMode === 'CSS1Compat' ? '<!doctype html>\n' : '';
    return { html: doctype + copy.outerHTML, title: document.title, url: location.href, missing };
})();
