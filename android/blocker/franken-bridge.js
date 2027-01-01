// franken bridge: lets the app drive ublock through geckoview native messaging.
// this file is added to ublock's background page by tools/prepare-ublock.sh,
// ublock itself is otherwise unmodified. it loads ahead of ublock's start.js, so everything it wraps below is wrapped
// before ublock starts. the imports are start.js's own, in its order

import './vapi-common.js';
import './vapi-background.js';
import './vapi-background-ext.js';
import './commands.js';
import './messaging.js';
import './storage.js';
import µb from './background.js';
import io from './assets.js';
import { onlyOn, withoutHidden } from './franken-hidden.js';

const DEFAULT_LISTS = [
    'user-filters',
    'ublock-filters', 'ublock-badware', 'ublock-privacy', 'ublock-unbreak',
    'ublock-quick-fixes', 'easylist', 'easyprivacy', 'urlhaus-1', 'plowe-0',
];
// cookie notices: fanboy-cookiemonster and adguard-cookies are the main lists, the ublock-cookies-* ones only patch them
const BASE = [
    ...DEFAULT_LISTS, 'adguard-spyware-url', 'adguard-mobile-app-banners',
    'fanboy-cookiemonster', 'ublock-cookies-easylist', 'adguard-cookies', 'ublock-cookies-adguard',
];
const LISTS = {
    standard: BASE,
    strict: [
        ...BASE,
        'adguard-mobile', 'ublock-annoyances', 'easylist-annoyances', 'easylist-chat',
        'easylist-newsletters', 'easylist-notifications', 'adguard-popup-overlays',
        'fanboy-ai-suggestions',
    ],
};

// true when the level's lists are the ones selected, no more and no fewer
const isLevel = name => {
    const have = new Set(µb.selectedFilterLists);
    return LISTS[name].length === have.size && LISTS[name].every(k => have.has(k));
};

const blockedFor = url => {
    let blocked = 0;
    for (const store of µb.pageStores.values()) {
        if (store.rawURL === url) {
            blocked = Math.max(blocked, store.counts.blocked.any);
        }
    }
    return blocked;
};

const DARK_CSS = `html { filter: invert(1) hue-rotate(180deg) !important; background: #fff !important; }
img, video, picture, canvas, svg image, iframe, [style*="background-image"] { filter: invert(1) hue-rotate(180deg) !important; }`;

// start.js hasn't run yet when this module does, so there's no isReadyPromise at first
const whenReady = () => new Promise(resolve => {
    const check = () => µb.isReadyPromise ? resolve(µb.isReadyPromise) : setTimeout(check, 50);
    check();
});

// collapsed sections (wikipedia's mobile skin, any details-style accordion) are hidden until found, still part of the
// article but readability drops anything hidden, so they're opened up in the copy it reads
const OPEN_JS = `const franken_open = d => { for (const e of d.querySelectorAll('[hidden="until-found"]')) { e.removeAttribute('hidden'); } return d; };`;

// rebuilds the page as a clean article, Readability.js is loaded into the same content script sandbox first
const READER_JS = `(() => {
    const article = new Readability(franken_open(document.cloneNode(true))).parse();
    if (!article || !article.content) { return false; }
    const esc = t => String(t ?? '').replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c]);
    const meta = [article.byline, article.siteName].filter(Boolean).map(esc).join(' · ');
    document.documentElement.innerHTML = '<head><meta name="viewport" content="width=device-width,initial-scale=1"><title>' + esc(article.title) + '</title><style>'
        + ':root{color-scheme:light dark}body{max-width:40em;margin:0 auto;padding:24px 20px 120px;font:19px/1.6 Georgia,serif;color:#1c1c1c;background:#fbfaf6}'
        + 'h1{font:700 1.5em/1.25 sans-serif;margin:0 0 .4em}.meta{font:14px sans-serif;opacity:.65;margin-bottom:2em}'
        + 'img,video,figure{max-width:100%;height:auto}a{color:#1f8a5b}pre{overflow:auto}table{display:block;overflow:auto}'
        + '@media (prefers-color-scheme:dark){body{color:#e4e4e0;background:#141614}a{color:#5fc896}}'
        + '</style></head><body><h1>' + esc(article.title) + '</h1><div class="meta">' + meta + '</div>' + article.content + '</body>';
    window.scrollTo(0, 0);
    return true;
})()`;

// the article as a list of paragraphs for read aloud. containers that hold paragraphs are skipped so their
// paragraphs are read once. code, tables and footnote markers are left out, they make no sense spoken
const TEXT_JS = `(() => {
    const article = new Readability(franken_open(document.cloneNode(true))).parse();
    if (!article || !article.content) { return null; }
    const doc = new DOMParser().parseFromString(article.content, 'text/html');
    for (const e of doc.querySelectorAll('table, pre, sup.reference, sup.noprint')) { e.remove(); }
    const parts = [];
    for (const el of doc.body.querySelectorAll('h1,h2,h3,h4,h5,h6,p,li,blockquote,figcaption')) {
        if (el.querySelector('p,li,blockquote')) { continue; }
        const t = el.textContent.replace(/\\[(\\d+|[a-z]|citation needed)\\]/g, '').replace(/\\s+/g, ' ').trim();
        if (t) { parts.push(t); }
    }
    return { title: article.title || document.title, parts };
})()`;

// the picker's save, the only thing that calls this with a page
const { createUserFilters } = µb;
µb.createUserFilters = function(details) {
    const { filters, docURL } = details;
    return createUserFilters.call(this, docURL ? { ...details, filters: onlyOn(filters, docURL) } : details);
};

const activeTab = async () => (await browser.tabs.query({ active: true }))[0];

// a reopened tab is blank until its page is let through and the site answers. false when that takes too long or the tab
// closes, so a tap can't open the picker on some later page
const PAGE_WAIT_MS = 30_000;
const waitingTabs = new Set();
const firstPage = tabId => new Promise(resolve => {
    const done = ok => {
        clearTimeout(timer);
        browser.tabs.onUpdated.removeListener(updated);
        browser.tabs.onRemoved.removeListener(removed);
        waitingTabs.delete(tabId);
        resolve(ok);
    };
    const updated = (id, { url }) => { if (id === tabId && url && url !== 'about:blank') { done(true); } };
    const removed = id => { if (id === tabId) { done(false); } };
    const timer = setTimeout(done, PAGE_WAIT_MS, false);
    waitingTabs.add(tabId);
    browser.tabs.onUpdated.addListener(updated);
    browser.tabs.onRemoved.addListener(removed);
});

const handle = async msg => {
    await whenReady();
    switch (msg.type) {
    case 'stats':
        return { blocked: blockedFor(msg.url), trusted: µb.trustedSites.isTrusted(msg.url) };
    case 'setTrusted':
        µb.toggleTrustedStatus(msg.url, '', msg.trusted);
        return { trusted: µb.trustedSites.isTrusted(msg.url) };
    case 'setLevel': {
        const level = Object.hasOwn(LISTS, msg.level) ? msg.level : 'standard';
        if (isLevel(level)) { return { changed: false }; }
        await µb.applyFilterListSelection({ toSelect: LISTS[level], merge: false });
        await µb.loadFilterLists();
        return { changed: true };
    }
    case 'pick': {
        const tab = await activeTab();
        if (!tab) { return { ok: false }; }
        // a picker opened in the blank tab is gone as soon as the page arrives
        if (tab.url === 'about:blank') {
            if (waitingTabs.has(tab.id) || !await firstPage(tab.id)) { return { ok: false }; }
            if ((await activeTab())?.id !== tab.id) { return { ok: false }; }
        }
        await µb.elementPickerExec(tab.id, 0);
        return { ok: true };
    }
    case 'resetHidden': {
        const saved = await µb.loadUserFilters();
        const { content, removed } = withoutHidden(saved.content, msg.hostname);
        if (removed > 0) {
            await µb.saveUserFilters(content);
            await µb.loadFilterLists();
        }
        return { removed };
    }
    case 'dark': {
        const tab = await activeTab();
        if (!tab) { return { ok: false }; }
        if (msg.on) {
            await browser.tabs.insertCSS(tab.id, { code: DARK_CSS, allFrames: false, runAt: 'document_start', cssOrigin: 'user' });
        } else {
            await browser.tabs.removeCSS(tab.id, { code: DARK_CSS, allFrames: false, cssOrigin: 'user' });
        }
        return { ok: true };
    }
    case 'reader': {
        const tab = await activeTab();
        if (!tab) { return { ok: false, error: 'no active tab' }; }
        if (!msg.on) {
            await browser.tabs.reload(tab.id);
            return { ok: true };
        }
        await browser.tabs.executeScript(tab.id, { file: '/js/Readability.js' });
        const [ok] = await browser.tabs.executeScript(tab.id, { code: OPEN_JS + READER_JS });
        return ok === true ? { ok: true } : { ok: false, error: `no article (${typeof ok})` };
    }
    case 'text': {
        const tab = await activeTab();
        if (!tab) { return { error: 'no active tab' }; }
        await browser.tabs.executeScript(tab.id, { file: '/js/Readability.js' });
        const [article] = await browser.tabs.executeScript(tab.id, { code: OPEN_JS + TEXT_JS });
        return article ?? { error: 'no article' };
    }
    case 'offline': {
        const tab = await activeTab();
        if (!tab) { return { error: 'no active tab' }; }
        const [page] = await browser.tabs.executeScript(tab.id, { file: '/js/franken-offline.js' });
        return page ?? { error: 'nothing came back' };
    }
    default:
        return { error: `unknown ${msg.type}` };
    }
};

// google's eu consent form breaks under the filter lists, which locks people out of google and the chrome web store.
// trusted once on first run, so the user can still turn blocking back on there
const DEFAULT_TRUSTED = ['https://consent.google.com/', 'https://consent.youtube.com/'];
whenReady().then(() => {
    if (localStorage.getItem('franken-defaults') === '1') { return; }
    for (const url of DEFAULT_TRUSTED) { µb.toggleTrustedStatus(url, '', true); }
    localStorage.setItem('franken-defaults', '1');
});

// without a selfie ublock rebuilds its whole engine from the lists on every start, about a second longer on a phone.
// it writes one 53s after the lists change, which a short mobile session never reaches (open a link, read, leave),
// so the next cold start pays again. 15s still keeps the write off the first page load
const SELFIE_DELAY_S = 15;
let appPort = null;
whenReady().then(() => {
    µb.hiddenSettings.selfieDelayInSeconds = SELFIE_DELAY_S;
    // a selfie cut short (the process was killed mid write) fails to load without being marked invalid, so ublock
    // never writes a new one and every start rebuilds from the lists. mark it so the timer below replaces it
    if (!String(µb.supportStats.allReadyAfter).includes('selfie') && !µb.selfieIsInvalid) {
        µb.selfieManager.destroy();
    }
    setTimeout(() => {
        if (!µb.selfieIsInvalid) { return; }
        const t0 = Date.now();
        µb.selfieManager.create().then(() => appPort?.postMessage({ type: 'selfie', ms: Date.now() - t0 }));
    }, SELFIE_DELAY_S * 1000);
});

// one list expires every 12 hours and most get small patches every 5, and after any of them ublock rebuilds the whole
// engine from every list, seconds of cpu on a phone. so they're fetched together, once a day at most, while franken is
// on screen and off mobile data. past three days they're fetched whatever the phone is doing
const DAY_MS = 86_400_000;
const LISTS_KEY = 'franken-lists-updated';
const MAX_LIST_AGE_MS = 3 * DAY_MS;
// even a try that reaches nothing makes ublock rebuild its engine, and ublock would have another go every hour
const TRIED_KEY = 'franken-lists-tried';
const RETRY_MS = 4 * 3_600_000;

// a clock that was set back would otherwise hold updates off until it catches up
const since = key => {
    const age = Date.now() - Number(localStorage.getItem(key));
    return age < 0 ? MAX_LIST_AGE_MS : age;
};

const phoneWaiters = [];
const answerPhone = answer => phoneWaiters.splice(0).forEach(resolve => resolve(answer));
const askPhone = () => new Promise(resolve => {
    if (!appPort) { return resolve({ front: false, metered: true }); }
    phoneWaiters.push(resolve);
    appPort.postMessage({ type: 'phone' });
});

// one that has never arrived leaves a hole, which isn't the same as being a day old
const listMissing = async () => {
    const lists = await io.metadata();
    return µb.selectedFilterLists.some(key => lists[key]?.hasRemoteURL && !lists[key].hasLocalURL && !lists[key].cached);
};

const listsDue = async () => {
    const age = since(LISTS_KEY);
    if (age < DAY_MS || since(TRIED_KEY) < RETRY_MS) { return false; }
    if (age >= MAX_LIST_AGE_MS || await listMissing()) { return true; }
    const { front, metered } = await askPhone();
    return front && !metered;
};

// the lists in the apk count as a day old, so a first run gets new ones at once on wi-fi and within two days otherwise
if (localStorage.getItem(LISTS_KEY) === null) { localStorage.setItem(LISTS_KEY, String(Date.now() - DAY_MS)); }

const { updateStart } = io;
io.updateStart = async function(details) {
    // now means somebody pressed update
    if (details.now !== true && !await listsDue()) { return µb.scheduleAssetUpdater(); }
    localStorage.setItem(TRIED_KEY, String(Date.now()));
    updateStart.call(this, details);
};
// ublock starts two seconds in when a list is twice as old as it should be, in the middle of the first page. only lists
// past the limit are worth that
const { scheduleAssetUpdater } = µb;
µb.scheduleAssetUpdater = function(details = {}) {
    const late = µb.hiddenSettings.autoUpdateDelayAfterLaunch * 1000;
    const hurried = details.auto === true && details.updateDelay < late && since(LISTS_KEY) < MAX_LIST_AGE_MS;
    return scheduleAssetUpdater.call(this, hurried ? { ...details, updateDelay: late } : details);
};
whenReady().then(() => {
    // the lists come from different servers, and the phone's radio stays on until the last one is in
    µb.hiddenSettings.autoUpdateAssetFetchPeriod = 1;
    const arrived = new Set();
    io.addObserver((topic, { assetKey, assetKeys, content }) => {
        if (topic === 'after-asset-updated' && content) { arrived.add(assetKey); }
        if (topic !== 'after-assets-updated') { return; }
        // ublock also names the lists it couldn't fetch here. one dead server shouldn't keep the rest from counting
        const got = assetKeys.filter(key => arrived.has(key)).length;
        if (got > 0 && got * 2 >= assetKeys.length) { localStorage.setItem(LISTS_KEY, String(Date.now())); }
        arrived.clear();
    });
});

// the app may not have registered its message delegate yet when ublock starts, so retry
let attempts = 0;
const connect = () => {
    const port = browser.runtime.connectNative('franken');
    appPort = port;
    port.onMessage.addListener(async msg => {
        if (msg.type === 'phone') { return answerPhone(msg); }
        let result;
        try {
            result = await handle(msg);
        } catch (e) {
            result = { error: String(e) };
        }
        port.postMessage({ id: msg.id, result });
    });
    port.onDisconnect.addListener(() => {
        appPort = null;
        answerPhone({ front: false, metered: true });
        if (attempts++ < 30) { setTimeout(connect, 1000); }
    });
    const tell = type => port.postMessage({
        type,
        after: `${Date.now() - vAPI.T0} ms${fromSelfie ? ' (selfie)' : ''}`,
        level: Object.keys(LISTS).find(isLevel),
    });
    filtering.then(() => tell('ready'));
};
let fromSelfie = false;
const { load } = µb.selfieManager;
µb.selfieManager.load = async (...args) => (fromSelfie = await load(...args));
// ublock adds this listener right after it lets go of the requests it held, so from here on it filters
const filtering = new Promise(resolve => {
    const { addListener } = vAPI.net;
    vAPI.net.addListener = function(which, ...rest) {
        addListener.call(this, which, ...rest);
        if (which !== 'onHeadersReceived') { return; }
        vAPI.net.addListener = addListener;
        resolve();
    };
});
connect();
