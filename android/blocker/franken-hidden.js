// what "hide items" saves and what "show hidden items again" takes back. ublock's picker writes one line per item under
// a "! date https://site" comment: host##selector for a page part, a plain block rule for an image or a frame

import punycode from '../lib/punycode.js';

const COSMETIC = /#(?:\$|\?|\$\?)?#/;
const OPTIONS = /\$~?[a-z\d-]+(?:=[^,]*)?(?:,~?[a-z\d-]+(?:=[^,]*)?)*$/i;

// ublock saves xn-- names in their readable form
const readable = host => host.includes('xn--') ? punycode.toUnicode(host) : host;
const siteOf = rule => (rule.match(OPTIONS)?.[0] ?? '').match(/[$,](?:domain|from)=([^,]*)/i)?.[1];

// a block rule from the picker names only the image, so it would block that image on every site
export const onlyOn = (filters, url) => {
    const host = readable(new URL(url).hostname);
    if (!host) { return filters; }
    return filters.split('\n').map(rule => {
        if (!rule.trim() || rule.startsWith('!') || COSMETIC.test(rule) || siteOf(rule)) { return rule; }
        return `${rule}${OPTIONS.test(rule) ? ',' : '$'}domain=${host}`;
    }).join('\n');
};

// host comes without its www, the picker saves whichever name the page had. block rules saved by 0.2.18 and older
// name no site, so those go by the comment above them
export const withoutHidden = (content, host) => {
    const names = [readable(host), `www.${readable(host)}`];
    let removed = 0, here = false;
    const kept = [];
    for (const line of content.split('\n')) {
        if (line.startsWith('!')) {
            here = names.includes(readable(line.match(/https?:\/\/([^\s/:]+)/)?.[1] ?? ''));
            kept.push(line);
            continue;
        }
        const cosmetic = line.search(COSMETIC);
        const site = cosmetic === -1 ? siteOf(line) : line.slice(0, cosmetic);
        if (line.trim() && (site === undefined ? here : names.includes(site))) { removed++; } else { kept.push(line); }
    }
    return { content: kept.join('\n'), removed };
};
