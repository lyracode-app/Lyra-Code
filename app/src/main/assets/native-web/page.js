function (args) {
    const clean = value => (value || '').replace(/\s+/g, ' ').trim();
    const ignored = [
        'script', 'style', 'noscript', 'template', 'svg', 'canvas', 'iframe', 'nav', 'footer',
        'aside', 'form', 'body > header', '[role="navigation"]', '[role="dialog"]', '[hidden]', '[aria-hidden="true"]'
    ].join(',');
    const ads = args.ads || '';
    const visible = element => {
        if (!element.getClientRects().length || element.closest('[hidden],[aria-hidden="true"],[inert]')) return false;
        if (ads && element.closest(ads)) return false;
        const style = getComputedStyle(element);
        return style.visibility !== 'hidden' && style.visibility !== 'collapse';
    };
    const heading = clean(document.querySelector('h1')?.innerText);
    const gated = /^(?:403(?: forbidden)?|access denied|forbidden|just a moment[.… ]*|attention required!?(?:\s*\|\s*cloudflare)?|verify (?:that )?you are human|安全验证|請完成安全驗證|请完成安全验证|人机验证)$/i;
    const blocked = gated.test(clean(document.title)) || gated.test(heading) ||
        (!document.querySelector('main,article') && /^(verify you are human|checking your browser|enable javascript and cookies)/i.test(clean(document.body?.innerText).slice(0, 100)));

    const blockTags = new Set(['ADDRESS', 'ARTICLE', 'BLOCKQUOTE', 'DD', 'DIV', 'DL', 'DT',
        'FIGCAPTION', 'FIGURE', 'H1', 'H2', 'H3', 'H4', 'H5', 'H6', 'LI', 'MAIN', 'OL', 'P',
        'PRE', 'SECTION', 'TABLE', 'TR', 'UL']);
    function textOf(root, limit) {
        let text = '';
        let visited = 0;
        function walk(node, depth) {
            if (++visited > 22000 || text.length >= limit || depth > 120) return;
            if (node.nodeType === Node.TEXT_NODE) {
                text += (node.nodeValue || '').replace(/[ \t\r\n]+/g, ' ');
                return;
            }
            if (node.nodeType !== Node.ELEMENT_NODE || node.matches(ignored) ||
                (ads && node.matches(ads))) return;
            const style = getComputedStyle(node);
            if (style.display === 'none' || style.visibility === 'hidden' || style.visibility === 'collapse') return;
            if (node.tagName === 'PRE') {
                text += '\n\n' + (node.innerText || '') + '\n\n';
                return;
            }
            if (node.tagName === 'BR') text += '\n';
            const block = blockTags.has(node.tagName);
            if (block) text += '\n';
            if (node.tagName === 'LI') text += '- ';
            for (const child of node.childNodes) {
                if (visited > 22000 || text.length >= limit) break;
                walk(child, depth + 1);
            }
            if (node.tagName === 'TD' || node.tagName === 'TH') text += ' | ';
            if (block) text += '\n';
        }
        if (root) walk(root, 0);
        return text.replace(/[ \t]+\n/g, '\n').replace(/\n{3,}/g, '\n\n').trim().slice(0, limit);
    }

    if (args.action === 'read') {
        const result = {title: document.title, url: location.href, text: '', extraction: 'webview_visible_dom', blocked};
        if (blocked) return result;
        const candidates = document.querySelectorAll('article,main,[role="main"],[itemprop="articleBody"],.article-body,.post-content,.entry-content,#content');
        let score = 0;
        for (const element of Array.from(candidates).slice(0, 12)) {
            if (!visible(element)) continue;
            const text = textOf(element, 30000);
            const links = element.querySelectorAll('a').length;
            const candidateScore = text.length / (1 + links / Math.max(20, text.length / 30));
            if (candidateScore > score) {
                score = candidateScore;
                result.text = text;
            }
        }
        if (result.text.length < 80) {
            const body = textOf(document.body, 30000);
            if (body.length > result.text.length) result.text = body;
        }
        return result;
    }

    if (args.action === 'scroll') {
        if (blocked) return { error: 'Interactive verification requires a person.' };
        const delta = args.pixels;
        const hit = document.elementFromPoint(innerWidth / 2, innerHeight / 2);
        for (let element = hit; element && element !== document.body; element = element.parentElement) {
            if (element.scrollHeight > element.clientHeight && /auto|scroll/.test(getComputedStyle(element).overflowY)) {
                const before = element.scrollTop;
                element.scrollTop += delta;
                if (before !== element.scrollTop) return {ok: true};
            }
        }
        window.scrollBy(0, delta);
        return {ok: true};
    }

    const sensitive = element => element.matches('input[type=password],input[type=file],input[type=hidden]') ||
        /(?:password|one-time-code|cc-)/i.test(element.autocomplete || '');
    const elementLabel = element => clean(element.getAttribute('aria-label') ||
        Array.from(element.labels || []).map(label => label.innerText).join(' ') ||
        element.getAttribute('placeholder') || element.getAttribute('title') ||
        (element.matches('input,textarea,select,[contenteditable]') ? '' : element.innerText)).slice(0, 160);
    if (args.action === 'snapshot') {
        const elements = [];
        const controls = [];
        if (!blocked) for (const element of document.querySelectorAll(
            'a[href],button,input,textarea,select,summary,[role="button"],[role="link"],[contenteditable="true"]'
        )) {
            if (sensitive(element) || element.matches(':disabled') || !visible(element)) continue;
            elements.push(element);
            const entry = {id: elements.length, tag: element.tagName.toLowerCase(), label: elementLabel(element)};
            if (element.tagName === 'SELECT') {
                entry.options = Array.from(element.options).slice(0, 25).map((option, index) =>
                    ({index, label: clean(option.label).slice(0, 120), disabled: option.matches(':disabled')}));
            }
            controls.push(entry);
            if (elements.length >= 80) break;
        }
        window.__lyraBrowserSnapshot = { token: args.token, url: location.href, elements, controls };
        return {url: location.href, title: document.title, text: blocked ? '' : textOf(document.body, 6000), controls, blocked};
    }

    if (blocked) return {error: 'Interactive verification requires a person.'};
    const snapshot = window.__lyraBrowserSnapshot;
    const element = snapshot?.elements[args.element - 1];
    if (!element || snapshot.token !== args.token || snapshot.url !== location.href ||
        !element.isConnected || !visible(element) || sensitive(element) || element.matches(':disabled') ||
        snapshot.controls[args.element - 1].label !== elementLabel(element)) {
        return {error: 'The element is stale. Take a fresh snapshot.'};
    }
    if (args.action === 'click') {
        if (element.matches('a[download],a[target]:not([target="_self"])')) {
            return {error: 'This control opens a download or a separate window.'};
        }
        element.scrollIntoView({block: 'center'});
        element.click();
    } else if (args.action === 'type') {
        if (!element.matches('textarea,input:not([type]),input[type=text],input[type=search],input[type=email],input[type=url],input[type=tel],input[type=number]') ||
            element.readOnly) return {error: 'Choose an editable text field.'};
        element.focus();
        const prototype = element.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
        Object.getOwnPropertyDescriptor(prototype, 'value').set.call(element, args.text);
        element.dispatchEvent(new Event('input', {bubbles: true}));
        element.dispatchEvent(new Event('change', {bubbles: true}));
    } else if (args.action === 'select') {
        const option = element.options?.[args.option];
        if (!option || option.matches(':disabled')) return {error: 'Choose an available select option.'};
        element.selectedIndex = args.option;
        element.dispatchEvent(new Event('input', {bubbles: true}));
        element.dispatchEvent(new Event('change', {bubbles: true}));
    }
    return {ok: true};
}
