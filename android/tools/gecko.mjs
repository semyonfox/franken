// a headless desktop firefox with a tiny extension around blocker/franken-layout.js and franken-move.js, driven over webdriver bidi.
// needs openssl and FIREFOX set to a firefox binary, ideally the same major version as the geckoview in build.gradle.kts
import { execFileSync, spawn } from 'node:child_process';
import { copyFileSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:https';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const SCRIPTS = ['franken-layout.js', 'franken-move.js'];
const MANIFEST = {
    manifest_version: 2, name: 'layout test', version: '1', permissions: ['tabs', '<all_urls>'],
    browser_specific_settings: { gecko: { id: 'layout-test@franken' } },
    background: { page: 'background.html' },
    content_scripts: [{ matches: ['<all_urls>'], js: ['relay.js'], run_at: 'document_start' }],
};
const BACKGROUND = `import * as layout from './franken-layout.js';
browser.runtime.onMessage.addListener(({ channel, msg }, sender) => channel === 'franken-move' ? layout.onMoveMessage(msg, sender) : undefined);
const call = async ({ name, args }, { tab }) => {
    const t0 = performance.now();
    const value = name in layout ? await layout[name](tab.id, ...args) : await browser.tabs[name](tab.id, ...args);
    return { value, ms: performance.now() - t0 };
};
browser.runtime.onMessage.addListener((msg, sender) => msg.name ? call(msg, sender) : undefined);`;
const RELAY = `addEventListener('to-extension', async e => {
    const reply = await browser.runtime.sendMessage(JSON.parse(e.detail)).catch(err => ({ error: String(err) }));
    dispatchEvent(new CustomEvent('from-extension', { detail: JSON.stringify(reply) }));
});`;

// pages maps a path to its html
export async function openGecko(firefox, pages) {
    const dir = mkdtempSync(join(tmpdir(), 'franken-gecko-'));
    const ext = join(dir, 'ext');
    const profile = join(dir, 'profile');
    // the same folder names as in the ublock package
    mkdirSync(join(ext, 'js'), { recursive: true });
    mkdirSync(profile);
    writeFileSync(join(ext, 'manifest.json'), JSON.stringify(MANIFEST));
    writeFileSync(join(ext, 'background.html'), '<!doctype html><script type="module" src="js/background.js"></script>');
    writeFileSync(join(ext, 'js/background.js'), BACKGROUND);
    writeFileSync(join(ext, 'relay.js'), RELAY);
    for (const f of SCRIPTS) { copyFileSync(join(import.meta.dirname, '../blocker', f), join(ext, 'js', f)); }
    writeFileSync(join(profile, 'user.js'), 'user_pref("network.dns.localDomains", "campus.example,other.example");\n');
    execFileSync('openssl', ['req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-days', '2', '-subj', '/CN=campus.example',
        '-keyout', join(dir, 'key.pem'), '-out', join(dir, 'cert.pem')], { stdio: 'ignore' });

    const server = createServer({ key: readFileSync(join(dir, 'key.pem')), cert: readFileSync(join(dir, 'cert.pem')) }, (req, res) => {
        res.setHeader('content-type', 'text/html; charset=utf-8');
        res.end(pages[req.url.split('?')[0]] ?? '');
    });
    await new Promise(done => server.listen(0, '127.0.0.1', done));

    const browser = spawn(firefox, ['--headless', '--no-remote', '--profile', profile, '--remote-debugging-port', '0'], { stdio: ['ignore', 'ignore', 'pipe'] });
    const exited = new Promise(done => browser.once('close', done));
    const close = async () => {
        browser.kill();
        await exited;
        server.close();
        server.closeAllConnections();
        rmSync(dir, { recursive: true, force: true });
    };
    try {
        const address = await new Promise((found, failed) => {
            let log = '';
            browser.stderr.on('data', d => {
                log += d;
                const url = /listening on (ws:\S+)/.exec(log)?.[1];
                if (url) { found(url); }
            });
            browser.once('error', failed);
            exited.then(() => failed(new Error(`firefox stopped: ${log.slice(-500)}`)));
        });
        const socket = new WebSocket(`${address}/session`);
        await new Promise((open, failed) => { socket.onopen = open; socket.onerror = failed; });
        const waiting = new Map();
        socket.onmessage = ({ data }) => {
            const m = JSON.parse(data);
            const w = waiting.get(m.id);
            if (!w) { return; }
            waiting.delete(m.id);
            if (m.type === 'error') { w.reject(new Error(`${m.error}: ${m.message}`)); } else { w.resolve(m.result); }
        };
        let id = 0;
        const send = (method, params) => new Promise((resolve, reject) => {
            waiting.set(++id, { resolve, reject });
            socket.send(JSON.stringify({ id, method, params }));
        });
        const { capabilities } = await send('session.new', { capabilities: { alwaysMatch: { acceptInsecureCerts: true } } });
        await send('webExtension.install', { extensionData: { type: 'path', path: ext } });
        const { contexts: [{ context }] } = await send('browsingContext.getTree', {});

        const run = async code => {
            const r = await send('script.evaluate', { expression: `(async () => JSON.stringify(await (${code})) ?? null)()`, target: { context }, awaitPromise: true });
            if (r.type === 'exception') { throw new Error(r.exceptionDetails.text); }
            return r.result.value === undefined ? undefined : JSON.parse(r.result.value);
        };
        return {
            version: capabilities.browserVersion,
            origin: (host = 'campus.example') => `https://${host}:${server.address().port}`,
            open: url => send('browsingContext.navigate', { context, url, wait: 'complete' }),
            press: (...keys) => send('input.performActions', { context, actions: [{ type: 'key', id: 'keys',
                actions: keys.flatMap(value => [{ type: 'keyDown', value }, { type: 'keyUp', value }]) }] }),
            tap: (x, y) => send('input.performActions', { context, actions: [{ type: 'pointer', id: 'finger', parameters: { pointerType: 'touch' },
                actions: [{ type: 'pointerMove', x: Math.round(x), y: Math.round(y) }, { type: 'pointerDown', button: 0 }, { type: 'pointerUp', button: 0 }] }] }),
            // evaluates an expression in the page
            run,
            // calls a function of franken-layout.js on this tab, or of browser.tabs
            extension: async (name, ...args) => {
                const reply = await run(`new Promise(done => {
                    addEventListener('from-extension', e => done(JSON.parse(e.detail)), { once: true });
                    dispatchEvent(new CustomEvent('to-extension', { detail: ${JSON.stringify(JSON.stringify({ name, args }))} }));
                })`);
                if (reply.error) { throw new Error(reply.error); }
                return reply;
            },
            close,
        };
    } catch (e) {
        await close();
        throw e;
    }
}
