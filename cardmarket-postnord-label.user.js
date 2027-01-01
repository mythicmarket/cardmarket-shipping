// ==UserScript==
// @name         Cardmarket → PostNord Label
// @namespace    http://tampermonkey.net/
// @version      1.25
// @updateURL    https://raw.githubusercontent.com/mythicmarket/cardmarket-shipping/main/cardmarket-postnord-label.user.js
// @downloadURL  https://raw.githubusercontent.com/mythicmarket/cardmarket-shipping/main/cardmarket-postnord-label.user.js
// @match        https://www.cardmarket.com/*/Orders/*
// @match        https://www.svenskamagic.com/torget/index.php*
// @match        https://svenskamagic.com/torget/index.php*
// @grant        GM_xmlhttpRequest
// @connect      localhost
// @connect      mythicmarket.se
// ==/UserScript==
(function () {
    'use strict';
    const SERVER_URL = 'http://localhost:8081/api/labels';
    const BACKEND_URL = `${SERVER_URL}/generate`;
    // Tells the app which version is installed here, so it can say when there is a newer one.
    const HEADERS = {'Content-Type': 'application/json', 'X-Userscript-Version': GM_info.script.version};
    const NOT_RUNNING = 'Cardmarket Shipping är inte igång. Starta programmet från startmenyn och försök igen.';
    const DEFAULT_WEIGHT_GRAMS = 50; // fallback only, used if Cardmarket doesn't render a "(max. Ng)" hint
    const BUTTON_ID = 'postnord-label-btn';
    // Postal code format per shipping country, matched against the combined
    // "<zip> <city>" string Cardmarket renders in a single DOM node.
    const ZIP_PATTERNS = {
        'Sweden': /^(\d{3}\s?\d{2})\s+(.+)$/,
        'Portugal': /^(\d{4}-\d{3})\s+(.+)$/,
        'Poland': /^(\d{2}-\d{3})\s+(.+)$/,
        'Netherlands': /^(\d{4}\s?[A-Za-z]{2})\s+(.+)$/,
        'Ireland': /^([A-Za-z][A-Za-z0-9]{2}\s?[A-Za-z0-9]{4})\s+(.+)$/,
        // Buyers write the country prefix or leave it out: "LT-11201 Vilnius", "11201 Vilnius".
        'Latvia': /^((?:LV[-\s]?)?\d{4})\s+(.+)$/i,
        'Lithuania': /^((?:LT[-\s]?)?\d{5})\s+(.+)$/i,
        'Estonia': /^(\d{5})\s+(.+)$/,
        // "110 00 Praha": the default pattern would read zip "110", city "00 Praha".
        'Czech Republic': /^([A-Za-z]{0,2}-?\d{3}\s?\d{2})\s+(.+)$/,
        'Slovakia': /^([A-Za-z]{0,2}-?\d{3}\s?\d{2})\s+(.+)$/,
        'Greece': /^([A-Za-z]{0,2}-?\d{3}\s?\d{2})\s+(.+)$/,
        'United Kingdom': /^([A-Za-z]{1,2}\d[A-Za-z\d]?\s?\d[A-Za-z]{2})\s+(.+)$/,
    };
    // Covers most European formats not listed above: an optional 1-2 letter
    // prefix, optional dash, 3-5 digits, optional 1-2 letter suffix, with no
    // internal space (countries whose code contains a space, e.g. Sweden,
    // Netherlands, need their own explicit entry above).
    const DEFAULT_ZIP_PATTERN = /^([A-Za-z]{0,2}-?\d{3,5}[A-Za-z]{0,2})\s+(.+)$/;

    function shippingMethodCell() {
        return Array.from(document.querySelectorAll('dt'))
            .find(el => el.textContent.trim() === 'Shipping Method:')
            ?.nextElementSibling;
    }

    // Cardmarket's name for the shipping method, matched against the aliases in application.yaml.
    function shippingService() {
        const rawService = shippingMethodCell()
            ?.querySelector('span:not([data-bs-toggle]):not(.ms-1)')
            ?.textContent?.trim() ?? '';
        return rawService.replace(/\s*\(max\.\s*\d+g\)/, '').trim();
    }

    // The "(max. Ng)" hint lives in its own sibling span (class "ms-1 text-muted"),
    // not inside the service-name span.
    function extractMaxWeight() {
        const text = shippingMethodCell()?.querySelector('span.ms-1')?.textContent?.trim() ?? '';
        const match = text.match(/\(max\.\s*(\d+)g\)/);
        return match ? parseInt(match[1], 10) : DEFAULT_WEIGHT_GRAMS;
    }

    function extractAddress() {
        const name = document.querySelector('#ShippingAddress .Name')?.innerText.trim();
        const street2 = document.querySelector('#ShippingAddress .Extra')?.innerText.trim() || null;
        const street = document.querySelector('#ShippingAddress .Street')?.innerText.trim();
        const rawCity = document.querySelector('#ShippingAddress .City')?.innerText.trim();
        const country = document.querySelector('#ShippingAddress .Country')?.innerText.trim();
        if (!name || !street || !rawCity || !country) {
            throw new Error('Missing name/street/city/country on page. Is this an order page?');
        }
        const m = rawCity.match(ZIP_PATTERNS[country] ?? DEFAULT_ZIP_PATTERN);
        if (!m) {
            console.warn(`[postnord-label] No postal code pattern matched for country "${country}", city field "${rawCity}". Add an entry to ZIP_PATTERNS or widen DEFAULT_ZIP_PATTERN.`);
            throw new Error(`Could not parse postal code/city from "${rawCity}" (country: ${country}). See browser console for details.`);
        }
        const zip = m[1];
        const city = m[2];
        const serviceType = shippingService();
        const weightGrams = extractMaxWeight();
        const orderId = window.location.pathname.match(/\/Orders\/(\d+)/)?.[1] ?? 'unknown';
        const phoneDt = Array.from(document.querySelectorAll('dt'))
            .find(el => el.textContent.trim() === 'Phone Number:');
        const rawPhone = phoneDt?.nextElementSibling?.textContent?.trim() ?? null;
        const buyerPhone = rawPhone ? rawPhone.replace(/^00(\d+)-0?/, '+$1') : null;
        const emailDt = Array.from(document.querySelectorAll('dt'))
            .find(el => el.textContent.trim() === 'Email:');
        const buyerEmail = emailDt?.nextElementSibling
            ?.querySelector('span:not([data-bs-toggle])')
            ?.textContent?.trim() || null;
        return {
            // The server's field is optionalStreet; "street2" was silently ignored before 1.14.
            buyerName: name, street, optionalStreet: street2, postalCode: zip, city,
            countryName: country, orderId, serviceType,
            weightGrams, buyerPhone, buyerEmail
        };
    }

    // ---------------------------------------------------------------------
    // Services priced by the booked weight. Cardmarket only gives the shipping
    // method's maximum (2000 g for DHL, 1000 g for Postpaket utrikes, 200 g for Tracked Letter), so the weight is
    // estimated from the cards and can be corrected before booking.
    // Tracked Letter costs a fixed price plus a price per kg, and PostNord charges
    // extra when the booked weight is wrong, so it is never estimated below minGrams.
    // ---------------------------------------------------------------------
    const WEIGHT_ID = 'postnord-label-weight';
    const MAX_GRAMS = 2000;
    const TRACKED_LETTER = {title: 'Spårat brev', minGrams: 50, packagingKey: 'postnord-label-tracked-packaging'};
    const WEIGHT_PRICED = {
        // DHL orders are sent as PostNord Rek (application.yaml).
        'DHL Package size S': {title: 'Skickas som rek', minGrams: 1, packagingKey: 'postnord-label-rek-packaging'},
        'Tracked Letter': TRACKED_LETTER,
        'International Registered Letter (Online)': TRACKED_LETTER,
        // Parcels abroad are sent as Tracked Letter (application.yaml).
        'Postpaket utrikes': TRACKED_LETTER,
    };
    // Weight of the packaging itself. The box is measured: 34 cards in a box weighed 90 g.
    const PACKAGING = {brev: {name: 'Brev', grams: 15}, lada: {name: 'Låda', grams: 22}};

    // About 2 g per card plus packaging.
    const cardWeight = (cards, packaging = PACKAGING.brev) => cards * 2 + packaging.grams;

    // Empty when the order holds anything but single cards (boosters, boxes …).
    function estimatedWeight(packaging) {
        const summary = document.querySelector('#collapsibleSellerShipmentSummary') ?? document;
        const articles = parseInt(summary.querySelector('.article-count')?.textContent ?? '', 10) || 0;
        const singles = Array.from(document.querySelectorAll('h3'))
            .map(el => el.textContent.trim().match(/Singles \((\d+)\)$/))
            .reduce((sum, m) => sum + (m ? Number(m[1]) : 0), 0);
        return articles > 0 && singles === articles ? cardWeight(articles, packaging) : '';
    }

    function createWeightForm({title, minGrams, packagingKey}) {
        const box = document.createElement('div');
        box.id = WEIGHT_ID;
        box.style.cssText = 'margin-top:10px;font-size:13px;display:flex;gap:6px 10px;align-items:center;flex-wrap:wrap;';
        const packaging = document.createElement('select');
        packaging.style.cssText = 'padding:4px 6px;border:1px solid #999;border-radius:4px;';
        packaging.setAttribute('aria-label', 'Emballage');
        for (const [key, {name}] of Object.entries(PACKAGING)) packaging.add(new Option(name, key));
        const remembered = localStorage.getItem(packagingKey);
        packaging.value = remembered in PACKAGING ? remembered : 'brev';
        const label = document.createElement('label');
        label.textContent = 'Vikt (g) ';
        const weight = document.createElement('input');
        weight.type = 'number';
        weight.min = '1';
        weight.max = String(MAX_GRAMS);
        weight.title = 'Uppskattad vikt med emballage. Portot beror på vikten.';
        const estimate = () => {
            const grams = estimatedWeight(PACKAGING[packaging.value]);
            weight.value = grams === '' ? '' : String(Math.max(grams, minGrams));
        };
        estimate();
        packaging.onchange = () => {
            localStorage.setItem(packagingKey, packaging.value);
            estimate();
        };
        weight.style.cssText = 'width:80px;padding:4px 6px;border:1px solid #999;border-radius:4px;';
        label.append(weight);
        box.append(title, packaging, label);

        // Throws with a readable message when the weight can't be used.
        box.readWeight = () => {
            const grams = Number(weight.value);
            if (!Number.isInteger(grams) || grams < 1) throw new Error('Fyll i vikten i gram.');
            if (grams > MAX_GRAMS) throw new Error(`Försändelsen får väga högst ${MAX_GRAMS} g.`);
            return grams;
        };
        return box;
    }

    // ---------------------------------------------------------------------
    // Untracked letters are paid through PostNord's eLIN, per country and weight class. The app
    // counts the letter when the label is made; only the weight class has to come from here.
    // The booking itself keeps Cardmarket's maximum weight, like before.
    // ---------------------------------------------------------------------
    const ELIN_ID = 'postnord-label-elin';
    const ELIN_SERVICES = ['Priority Letter', 'Priority Letter (1:a-klassbrev)']; // UX in application.yaml
    const ELIN_LIMITS = [50, 100, 250, 500, 1000, 2000];

    function createElinForm() {
        const grams = estimatedWeight(PACKAGING.brev);
        const expected = grams === '' ? extractMaxWeight() : grams;
        const label = document.createElement('label');
        label.id = ELIN_ID;
        label.style.cssText = 'margin-top:10px;font-size:13px;display:flex;gap:6px 10px;align-items:center;flex-wrap:wrap;';
        const select = document.createElement('select');
        select.style.cssText = 'padding:4px 6px;border:1px solid #999;border-radius:4px;';
        ELIN_LIMITS.forEach((max, i) =>
            select.add(new Option(i === 0 ? `högst ${max} g` : `${ELIN_LIMITS[i - 1] + 1}–${max} g`, String(max))));
        select.value = String(ELIN_LIMITS.find(max => expected <= max) ?? ELIN_LIMITS.at(-1));
        const note = document.createElement('span');
        note.textContent = grams === '' ? 'kontrollera vikten' : `uppskattat ${grams} g`;
        label.append('Vikt i eLIN', select, note);
        label.readLimit = () => Number(select.value);
        return label;
    }

    // ---------------------------------------------------------------------
    // Customs declaration (CN22) for orders that leave the EU customs territory.
    // The form is prefilled from the order page and sent along with the booking;
    // the server puts the signed CN22 on the same label.
    // ---------------------------------------------------------------------
    const CUSTOMS_ID = 'postnord-label-customs';
    const CUSTOMS_ORIGIN_KEY = 'postnord-label-customs-origin';
    const CUSTOMS_HS_CODE = '950440'; // playing cards
    // Cardmarket's own tax numbers (help.cardmarket.com/en/TaxRequirements). They only
    // apply when Cardmarket has collected the buyer's VAT, which the page shows in a "Vat:" box.
    const CARDMARKET_VAT_NUMBERS = {
        'Norway': '2040360',
        'United Kingdom': 'GB378677330',
        'Switzerland': 'CHE-455.934.598',
        'Liechtenstein': 'CHE-455.934.598',
    };
    // Where the cards were printed, not where they are sent from.
    const CUSTOMS_ORIGINS = {US: 'USA', BE: 'Belgien', JP: 'Japan', CN: 'Kina', DE: 'Tyskland', SE: 'Sverige'};

    function leavesCustomsTerritory() {
        const country = document.querySelector('#ShippingAddress .Country')?.innerText.trim();
        return country in CARDMARKET_VAT_NUMBERS
            || Array.from(document.querySelectorAll('.alert'))
                .some(el => /leave your customs territory/i.test(el.textContent));
    }

    function customsDefaults() {
        const summary = document.querySelector('#collapsibleSellerShipmentSummary') ?? document;
        const quantity = parseInt(summary.querySelector('.article-count')?.textContent ?? '', 10) || '';
        // "1.234,56 €" → 1234.56. Article value only, without shipping.
        const rawValue = summary.querySelector('.item-value')?.textContent ?? '';
        const value = parseFloat(rawValue.replace(/[^\d,]/g, '').replace(',', '.')) || '';
        const country = document.querySelector('#ShippingAddress .Country')?.innerText.trim();
        const vatPaid = Array.from(document.querySelectorAll('h3'))
            .some(el => /^vat:?$/i.test(el.textContent.trim()));
        return {
            quantity, value,
            currency: rawValue.includes('£') ? 'GBP' : 'EUR',
            weightGrams: quantity ? cardWeight(quantity) : '',
            importerReference: (vatPaid && CARDMARKET_VAT_NUMBERS[country]) || '',
        };
    }

    function createCustomsForm() {
        const defaults = customsDefaults();
        const box = document.createElement('div');
        box.id = CUSTOMS_ID;
        box.style.cssText = 'margin-top:10px;padding:10px;border:1px solid #1a73e8;border-radius:4px;'
            + 'font-size:13px;display:grid;grid-template-columns:auto 1fr;gap:6px 10px;align-items:center;max-width:360px;';
        const title = document.createElement('strong');
        title.textContent = 'Tulldeklaration CN22';
        title.style.gridColumn = '1 / -1';
        box.append(title);

        const add = (text, field) => {
            const label = document.createElement('label');
            label.textContent = text;
            field.id = `${CUSTOMS_ID}-${box.children.length}`;
            label.htmlFor = field.id;
            field.style.cssText = 'padding:4px 6px;border:1px solid #999;border-radius:4px;min-width:0;width:100%;box-sizing:border-box;';
            box.append(label, field);
            return field;
        };
        const input = (text, value, attributes = {}) =>
            add(text, Object.assign(document.createElement('input'), attributes, {value: String(value)}));

        const description = input('Innehåll (engelska)', 'Trading cards');
        const quantity = input('Antal', defaults.quantity, {type: 'number', min: '1', step: '1'});
        const value = input(`Värde (${defaults.currency})`, defaults.value, {type: 'number', min: '0.01', step: '0.01'});
        const weight = input('Vikt (g)', defaults.weightGrams, {type: 'number', min: '1', step: '1'});
        const origin = document.createElement('select');
        origin.add(new Option('Välj land …', ''));
        for (const [code, name] of Object.entries(CUSTOMS_ORIGINS)) origin.add(new Option(name, code));
        add('Tryckt i', origin);
        origin.value = localStorage.getItem(CUSTOMS_ORIGIN_KEY) ?? '';
        const hsCode = input('HS-kod', CUSTOMS_HS_CODE);
        const reference = input('Importörens nr', defaults.importerReference);
        reference.title = 'Cardmarkets VOEC-/momsnummer när de tagit ut momsen, annars köparens nummer eller tomt';

        const note = document.createElement('small');
        note.textContent = 'Din namnteckning skrivs på deklarationen. Kontrollera uppgifterna innan du skriver ut.';
        note.style.gridColumn = '1 / -1';
        box.append(note);

        // Throws with a readable message when something is missing.
        box.readCustoms = () => {
            const customs = {
                description: description.value.trim(),
                quantity: Number(quantity.value),
                value: Number(value.value),
                currency: defaults.currency,
                weightGrams: Number(weight.value),
                hsCode: hsCode.value.replace(/[\s.]/g, ''),
                originCountry: origin.value,
                importerReference: reference.value.trim(),
                vatPaid: defaults.importerReference !== ''
                    && reference.value.trim() === defaults.importerReference,
            };
            const problems = [];
            if (!customs.description) problems.push('innehåll saknas');
            if (!Number.isInteger(customs.quantity) || customs.quantity < 1) problems.push('antal saknas');
            if (!(customs.value > 0)) problems.push('värde saknas');
            if (!Number.isInteger(customs.weightGrams) || customs.weightGrams < 1) problems.push('vikt saknas');
            if (!customs.originCountry) problems.push('välj landet där korten är tryckta');
            if (!/^\d{6,10}$/.test(customs.hsCode)) problems.push('HS-koden ska ha 6–10 siffror');
            if (problems.length) throw new Error(`Tulldeklarationen: ${problems.join(', ')}.`);
            localStorage.setItem(CUSTOMS_ORIGIN_KEY, customs.originCountry);
            return customs;
        };
        return box;
    }

    // The server's own error text. The response is a blob, so responseText can't be trusted.
    async function errorMessage(res) {
        const body = typeof res.response?.text === 'function' ? await res.response.text() : String(res.response ?? '');
        try {
            return JSON.parse(body).message || body;
        } catch {
            return body;
        }
    }

    // Puts the tracking number the server got from PostNord into Cardmarket's
    // "Tracking Code" box and returns the form, ready to submit. Returns null when
    // there is nothing to do: no number, no box (shipping method without tracking),
    // or Cardmarket already has this exact number.
    function fillTrackingNumber(trackingNumber) {
        if (!trackingNumber) return null;
        const input = document.querySelector(
            'form[action*="Shipment_SetTrackingNumber"] input[name="trackingNumber"]');
        if (!input || input.value.trim() === trackingNumber) return null;
        input.value = trackingNumber;
        input.dispatchEvent(new Event('input', {bubbles: true}));
        input.dispatchEvent(new Event('change', {bubbles: true}));
        input.style.outline = '2px solid #2e7d32';
        return input.form;
    }

    // Presses "Provide Tracking Number". Cardmarket then reloads the order page.
    function submitTrackingForm(form) {
        const submit = form.querySelector('[type="submit"]');
        if (form.requestSubmit) form.requestSubmit(submit || undefined);
        else if (submit) submit.click();
        else form.submit();
    }

    // Sent when the button appears. Older servers and a closed app simply don't answer.
    function sayHello() {
        GM_xmlhttpRequest({method: 'POST', url: `${SERVER_URL}/hello`, headers: HEADERS, onerror: () => {}});
    }

    function readHeader(rawHeaders, name) {
        const line = (rawHeaders || '').split(/\r?\n/)
            .find(l => l.toLowerCase().startsWith(name.toLowerCase() + ':'));
        return line ? line.slice(line.indexOf(':') + 1).trim() : null;
    }

    function setButtonState(btn, state) {
        const states = {
            idle: {text: 'Generate Label', color: '#1a73e8', disabled: false},
            loading: {text: 'Booking...', color: '#888', disabled: true},
            printed: {text: 'Printed ✓', color: '#2e7d32', disabled: true},
            downloaded: {text: 'Downloaded ✓', color: '#2e7d32', disabled: true},
            error: {text: 'Failed ✗', color: '#c62828', disabled: false},
        };
        const s = states[state];
        btn.innerText = s.text;
        btn.style.background = s.color;
        btn.disabled = s.disabled;
    }

    function injectButton() {
        const addressBlock = document.querySelector('#ShippingAddress');
        if (!addressBlock || document.getElementById(BUTTON_ID)) return;
        const btn = document.createElement('button');
        btn.id = BUTTON_ID;
        btn.innerText = 'Generate Label';
        btn.style.cssText = `
            margin-top: 10px;
            padding: 8px 14px;
            background: #1a73e8;
            color: white;
            border: none;
            border-radius: 4px;
            cursor: pointer;
            font-size: 13px;
            display: block;
        `;
        sayHello();
        btn.onclick = () => {
            let data;
            try {
                data = extractAddress();
                if (customsForm) data.customs = customsForm.readCustoms();
                if (weightForm) data.weightGrams = weightForm.readWeight();
                if (elinForm) data.letterGrams = elinForm.readLimit();
            } catch (err) {
                console.error('[postnord-label]', err);
                alert(err.message);
                return;
            }
            setButtonState(btn, 'loading');
            GM_xmlhttpRequest({
                method: 'POST',
                url: BACKEND_URL,
                headers: HEADERS,
                data: JSON.stringify(data),
                responseType: 'blob',
                onload: async (res) => {
                    if (res.status === 200) {
                        const trackingNumber = readHeader(res.responseHeaders, 'X-Tracking-Number');
                        if (trackingNumber) console.info('[postnord-label] Tracking number:', trackingNumber);
                        const trackingForm = fillTrackingNumber(trackingNumber);
                        // The server answers with an empty body when the label went
                        // straight to the printer. It only sends the ZPL back when
                        // printing is off or failed; download it only then.
                        const blob = new Blob([res.response ?? ''], {type: 'application/zpl'});
                        if (blob.size > 0) {
                            const link = document.createElement('a');
                            link.href = URL.createObjectURL(blob);
                            link.download = `label-${data.orderId}.zpl`;
                            link.click();
                            setButtonState(btn, 'downloaded');
                        } else {
                            setButtonState(btn, 'printed');
                        }
                        if (trackingForm) {
                            // Short pause so a ZPL download (if any) starts before the page reloads.
                            btn.innerText += ' · sending tracking…';
                            setTimeout(() => submitTrackingForm(trackingForm), 500);
                        } else {
                            setTimeout(() => setButtonState(btn, 'idle'), 3000);
                        }
                    } else {
                        const message = await errorMessage(res);
                        console.error('PostNord label error:', res.status, message);
                        setButtonState(btn, 'error');
                        alert(`Label generation failed (${res.status}):\n${message}`);
                    }
                },
                onerror: (err) => {
                    console.error('Backend unreachable:', err);
                    setButtonState(btn, 'error');
                    alert(NOT_RUNNING);
                }
            });
        };
        const customsForm = leavesCustomsTerritory() ? createCustomsForm() : null;
        if (customsForm) addressBlock.appendChild(customsForm);
        const weightPriced = WEIGHT_PRICED[shippingService()];
        const weightForm = weightPriced ? createWeightForm(weightPriced) : null;
        if (weightForm) addressBlock.appendChild(weightForm);
        const elinForm = ELIN_SERVICES.includes(shippingService()) ? createElinForm() : null;
        if (elinForm) addressBlock.appendChild(elinForm);
        addressBlock.appendChild(btn);
    }

    // ---------------------------------------------------------------------
    // Cardmarket sale page: look for the order's cards in the Shopify store Mythic Market.
    // The store's public product list says which singles are in stock, so nothing is opened when
    // none of them are. Otherwise the app "Mythic Market Lager" opens with the cards in the link,
    // in the same format as ArticlesInPaidOrders.csv. It does the exact matching and the removal,
    // and recognises a card whether it came from this button or from the file.
    // ---------------------------------------------------------------------
    const SHOP_ID = 'shopify-stock';
    const SHOP_PRODUCTS = 'https://mythicmarket.se/products.json?limit=250&page=';
    const SHOP_APP = 'https://admin.shopify.com/store/mythicmagicmarket/apps/mythic-market-lager';
    // Cardmarket's numbers in data-condition and data-language.
    const CM_CONDITIONS = ['', 'MT', 'NM', 'EX', 'GD', 'LP', 'PL', 'PO'];
    const CM_LANGUAGES = ['', 'English', 'French', 'German', 'Spanish', 'Italian', 'S-Chinese', 'Japanese',
        'Portuguese', 'Russian', 'Korean', 'T-Chinese'];

    // The single cards on the order page, with the values ArticlesInPaidOrders.csv has for them.
    function readOrderCards() {
        return Array.from(document.querySelectorAll('tr[data-article-id][data-condition]')).map(row => {
            const at = name => (row.getAttribute(`data-${name}`) ?? '').trim();
            const has = label => !!row.querySelector(
                `[aria-label="${label}"], [data-bs-original-title="${label}"], [title="${label}"]`);
            return {
                productId: at('product-id'), quantity: at('amount'), name: at('name'), expansion: at('expansion-name'),
                comment: at('comment'), condition: CM_CONDITIONS[at('condition')] ?? '', number: at('number'),
                language: CM_LANGUAGES[at('language')] ?? '', foil: has('Foil'), signed: has('Signed'),
            };
        });
    }

    function soldCardsCsv(orderId, cards) {
        const rows = [['Magic the Gathering Singles', 'Product ID', '-', 'Name', 'Expansion', 'Comments', 'Condition',
            'Collector Number', 'Language', 'Order ID', 'isFoil', 'isSigned']];
        for (const card of cards) {
            rows.push(['', card.productId, card.quantity, card.name, card.expansion, card.comment, card.condition,
                card.number, card.language, orderId, card.foil, card.signed]);
        }
        return rows.map(row => row.map(value => {
            const text = String(value);
            return /[;"\r\n]/.test(text) ? `"${text.replace(/"/g, '""')}"` : text;
        }).join(';')).join('\n');
    }

    function shopProducts(page) {
        return new Promise((resolve, reject) => {
            const fail = () => reject(new Error('Butiken svarar inte. Försök igen om en stund.'));
            GM_xmlhttpRequest({
                method: 'GET', url: SHOP_PRODUCTS + page, timeout: 20000, onerror: fail, ontimeout: fail,
                onload: res => {
                    try {
                        if (res.status !== 200) throw new Error(`HTTP ${res.status}`);
                        resolve(JSON.parse(res.responseText).products);
                    } catch (err) {
                        console.error('[shopify-stock]', err);
                        fail();
                    }
                },
            });
        });
    }

    // Names of the singles in stock. A title is the card name, then " - set" or " (version)".
    async function shopCardKeys() {
        const keys = new Set();
        for (let page = 1; ; page++) {
            const products = await shopProducts(page);
            for (const {product_type: type, title, variants} of products) {
                if (type === 'Singel' && variants.some(v => v.available)) keys.add(cardKey(title.split(/\s+[-–]\s|\s+\(/)[0]));
            }
            if (products.length < 250) return keys;
        }
    }

    function injectShopButton() {
        const addressBlock = document.querySelector('#ShippingAddress');
        const orderId = location.pathname.match(/\/Orders\/(\d+)/)?.[1];
        // Purchases have an address too, but their title is "Purchase #…".
        if (!addressBlock || !orderId || !/^Sale\b/.test(document.title) || document.getElementById(SHOP_ID)) return;
        const btn = element('button', {type: 'button', innerText: 'Ta bort kort från Shopify'});
        btn.style.cssText = 'padding: 8px 14px; background: #1a73e8; color: white; border: none; border-radius: 4px; cursor: pointer; font-size: 13px;';
        const result = element('div', {role: 'status'});
        result.style.cssText = 'margin-top: 6px; font-size: 13px;';
        const wrap = element('div', {id: SHOP_ID}, btn, result);
        wrap.style.cssText = 'margin-top: 10px;';
        btn.onclick = async () => {
            btn.disabled = true;
            result.textContent = 'Söker i butiken …';
            try {
                const inStock = await shopCardKeys();
                const found = readOrderCards().filter(card => inStock.has(cardKey(card.name)));
                if (!found.length) {
                    result.textContent = 'Inget av korten finns i butiken.';
                } else {
                    const href = `${SHOP_APP}?order=${encodeURIComponent(soldCardsCsv(orderId, found))}`;
                    const names = [...new Set(found.map(card => card.name))].join(', ');
                    // The link stays in case the browser blocks the new tab.
                    result.replaceChildren(`Finns kanske i butiken: ${names}. `,
                        element('a', {href, target: '_blank', rel: 'noopener', textContent: 'Öppna i Shopify'}));
                    window.open(href, '_blank', 'noopener');
                }
            } catch (err) {
                result.textContent = err.message;
            }
            btn.disabled = false;
        };
        addressBlock.appendChild(wrap);
    }

    // ---------------------------------------------------------------------
    // SvenskaMagic (Torget → Mina bizzar). The biz page shows the other
    // party's address as "<strong>NAMN'S ADRESS</strong><br>name<br>street
    // <br>zip city", always inside Sweden. There is no tracking box on
    // SvenskaMagic, so the tracking number is only shown next to the button.
    // ---------------------------------------------------------------------
    const SVM_CONTROLS_ID = 'postnord-label-svm';
    const SVM_SERVICES = [
        // value = alias in application.yaml (Cardmarket's shipping name)
        {label: '1:a-klassbrev', value: 'Priority Letter'},
        {label: 'Spårbart varubrev', value: 'Spårbart Varubrev (Hemleverans)'},
    ];

    function findSvmAddressBlock() {
        return Array.from(document.querySelectorAll('strong'))
            .find(el => /ADRESS$/i.test(el.textContent.trim()))
            ?.parentElement ?? null;
    }

    function extractSvmAddress(block) {
        // Text lines after the "<NAMN>'S ADRESS" heading, one per <br>.
        const lines = [];
        let current = '';
        let pastHeading = false;
        for (const node of block.childNodes) {
            if (node.nodeName === 'STRONG' && !pastHeading) { pastHeading = true; continue; }
            if (!pastHeading || node.id === SVM_CONTROLS_ID) continue;
            if (node.nodeName === 'BR') { lines.push(current); current = ''; continue; }
            current += node.textContent;
        }
        lines.push(current);
        const clean = lines.map(l => l.replace(/\s+/g, ' ').trim()).filter(Boolean);
        if (clean.length < 3) {
            throw new Error(`Hittar inte hela adressen (namn, gata, postnr ort): "${clean.join(' / ')}"`);
        }
        const name = clean[0];
        const zipLine = clean[clean.length - 1];
        const streets = clean.slice(1, -1);
        const m = zipLine.match(/^(\d{3}\s?\d{2})\s+(.+)$/);
        if (!m) {
            throw new Error(`Kan inte läsa postnummer och ort ur "${zipLine}". Svensk adress?`);
        }
        // Several street lines: the last one is the street, earlier ones (c/o, företag) go first.
        const street = streets[streets.length - 1];
        const optionalStreet = streets.length > 1 ? streets.slice(0, -1).join(', ') : null;
        const bizId = new URLSearchParams(window.location.search).get('bizid') ?? 'unknown';
        return {
            buyerName: name, street, optionalStreet, postalCode: m[1].replace(/\s/g, ''), city: m[2],
            countryName: 'Sweden', orderId: `svm-${bizId}`,
            buyerPhone: null, buyerEmail: null,
        };
    }

    function injectSvmButton() {
        if (new URLSearchParams(window.location.search).get('what') !== 'biz') return;
        const block = findSvmAddressBlock();
        if (!block || document.getElementById(BUTTON_ID)) return;

        const wrap = document.createElement('div');
        wrap.id = SVM_CONTROLS_ID;
        wrap.style.cssText = 'margin-top:10px;display:flex;gap:6px;align-items:center;flex-wrap:wrap;';

        const service = document.createElement('select');
        service.style.cssText = 'padding:6px;border-radius:4px;font-size:13px;';
        for (const s of SVM_SERVICES) service.add(new Option(s.label, s.value));

        const weight = document.createElement('input');
        weight.type = 'number';
        weight.min = '1';
        weight.value = String(DEFAULT_WEIGHT_GRAMS);
        weight.title = 'Vikt i gram';
        weight.style.cssText = 'width:70px;padding:6px;border-radius:4px;font-size:13px;';
        const grams = document.createElement('span');
        grams.textContent = 'g';

        const btn = document.createElement('button');
        btn.id = BUTTON_ID;
        btn.type = 'button';
        btn.style.cssText = 'padding:8px 14px;color:white;border:none;border-radius:4px;cursor:pointer;font-size:13px;';
        setButtonState(btn, 'idle');

        const tracking = document.createElement('span');
        tracking.style.cssText = 'font-size:13px;';

        sayHello();
        btn.onclick = () => {
            let data;
            try {
                data = extractSvmAddress(block);
            } catch (err) {
                console.error('[postnord-label]', err);
                alert(err.message);
                return;
            }
            data.serviceType = service.value;
            data.weightGrams = parseInt(weight.value, 10) || DEFAULT_WEIGHT_GRAMS;
            setButtonState(btn, 'loading');
            tracking.textContent = '';
            GM_xmlhttpRequest({
                method: 'POST',
                url: BACKEND_URL,
                headers: HEADERS,
                data: JSON.stringify(data),
                responseType: 'blob',
                onload: async (res) => {
                    if (res.status !== 200) {
                        const message = await errorMessage(res);
                        console.error('PostNord label error:', res.status, message);
                        setButtonState(btn, 'error');
                        alert(`Label generation failed (${res.status}):\n${message}`);
                        return;
                    }
                    const trackingNumber = readHeader(res.responseHeaders, 'X-Tracking-Number');
                    if (trackingNumber) {
                        tracking.textContent = `Spårning: ${trackingNumber}`;
                        navigator.clipboard?.writeText(trackingNumber).catch(() => {});
                    }
                    const blob = new Blob([res.response ?? ''], {type: 'application/zpl'});
                    if (blob.size > 0) {
                        const link = document.createElement('a');
                        link.href = URL.createObjectURL(blob);
                        link.download = `label-${data.orderId}.zpl`;
                        link.click();
                        setButtonState(btn, 'downloaded');
                    } else {
                        setButtonState(btn, 'printed');
                    }
                    setTimeout(() => setButtonState(btn, 'idle'), 3000);
                },
                onerror: (err) => {
                    console.error('Backend unreachable:', err);
                    setButtonState(btn, 'error');
                    alert(NOT_RUNNING);
                }
            });
        };

        wrap.append(service, weight, grams, btn, tracking);
        block.appendChild(wrap);
    }

    // ---------------------------------------------------------------------
    // SvenskaMagic: remove cards sold on Cardmarket from the have list
    // (Torget → Min have/want). Reads the same ArticlesInPaidOrders.csv as Scroll Rack:
    //   1. a search per name in "Ändra din have" gives the rows with id, set and condition,
    //   2. the chosen rows are sent like SvenskaMagic's own form does when the bin is ticked,
    //      but with only those rows in it, and the search is repeated to see that they are gone.
    // SvenskaMagic's own CSV export was tried first, but its job queue can stand still for minutes.
    // Only sure matches are ticked beforehand. Removed cards are saved as a CSV that
    // SvenskaMagic can import again.
    // ---------------------------------------------------------------------
    const SOLD_ID = 'svm-sold';
    const SOLD_HANDLED = 'svm-sold-handled'; // order line → number of copies already removed
    const SOLD_LOG = 'svm-sold-log';
    const SVM_SEARCH = '/torget/index.php?action=sok&what=change_have&order=datum&antalkortpersida=1000&query=';
    const CONDITIONS = {
        MT: 'Near Mint', NM: 'Near Mint', EX: 'Excellent', GD: 'Fine', LP: 'Good', PL: 'Poor', PO: 'Poor',
    };
    const SCALE = ['Near Mint', 'Excellent', 'Fine', 'Good', 'Poor'];
    const LANGUAGES = {
        English: 'Engelska', Italian: 'Italienska', French: 'Franska', German: 'Tyska', Spanish: 'Spanska',
        Portuguese: 'Portugisiska', Russian: 'Ryska', Japanese: 'Japanska', Korean: 'Koreanska',
        'S-Chinese': 'F. Kinesiska', 'T-Chinese': 'T. Kinesiska',
    };

    const plain = text => text.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()
        .replace(/['’]/g, '').replace(/&/g, ' and ').replace(/[^a-z0-9]+/g, ' ').trim();

    // Only the front of double-faced cards: the two sites write the back differently.
    const frontName = name => name.replace(/\s*\(V\.\d+\)/g, '').replace(/ v\. ?\w+$/, '').split(/\s\/\/?\s/)[0].trim();
    const cardKey = name => plain(frontName(name));

    // Expansions that are named differently, Cardmarket's name first. Everything is compared
    // after plain() and without the parts setKey() strips, so only real differences are listed.
    const SET_ALIASES = Object.fromEntries([
        ['Fourth Edition', '4th Edition'], ['Fifth Edition', '5th Edition'], ['Sixth Edition', '6th Edition'],
        ['Seventh Edition', '7th Edition'], ['Eighth Edition', '8th Edition'], ['Ninth Edition', '9th Edition'],
        ['Tenth Edition', '10th Edition'], ['Core 2019', 'Core Set 2019'], ['Core 2020', 'Core Set 2020'],
        ['Core 2021', 'Core Set 2021'], ['Ravnica: City of Guilds', 'Ravnica'],
        ['Commander Anthology II', 'Commander Anthology 2018'], ['Mystical Archive', 'Strixhaven Mystical Archive'],
        ['Enchanting Tales', 'Wilds of Eldraine: Enchanting Tales'],
        ['Retro Frame Artifacts', "The Brothers' War Retro Artifacts"],
        ['The Lord of the Rings: Tales of Middle-earth Holiday Release', 'The Lord of the Rings Holiday Release'],
        ['Universes Beyond: Warhammer 40,000', 'Warhammer 40K Commander'],
        ['Commander: Ikoria', 'Commander 2020'], ['Commander: Strixhaven', 'Commander 2021'],
        ['Commander: Innistrad: Midnight Hunt', 'Midnight Hunt Commander'],
        ['Commander: Innistrad: Crimson Vow', 'Crimson Vow Commander'],
        ['Commander: Kamigawa: Neon Dynasty', 'Neon Dynasty Commander'],
        ['Commander: Streets of New Capenna', 'New Capenna Commander'],
        ['Commander: The Lord of the Rings: Tales of Middle-earth', 'Tales of Middle-earth Commander'],
        ['Time Spiral Remastered: Extras', 'Time Spiral Remastered Timeshifted'],
    ].map(([from, to]) => [plain(from), to]));

    // "Commander: Modern Horizons 3: Extras" and "Modern Horizons 3 Commander Variants" → the same key.
    function setKey(expansion) {
        let name = SET_ALIASES[plain(expansion)] ?? expansion;
        let kind = '';
        if (/^Secret Lair Drop/i.test(name)) return 'secret lair';
        if (/^Mystery Booster 2/i.test(name)) return 'mystery booster 2';
        name = name.replace(/^Universes Beyond: /i, '').replace(/^Magic: The Gathering (?=Foundations)/i, '');
        const strip = (pattern, tag) => {
            if (!pattern.test(name)) return;
            name = name.replace(pattern, '');
            kind += tag;
        };
        strip(/^Promo Packs - |: Promos$/i, '|promo');
        strip(/: Extras$| Extras$| Variants$| - (Borderless|Showcase|Retro|Foils)$| Collector Boosters$| Halo Foils$/i, '|extra');
        strip(/^Commander: | Commander$/i, '|commander');
        return plain(name).replace(/^the /, '') + kind;
    }

    const baseSet = expansion => setKey(expansion).split('|')[0];

    // Splits CSV text into rows of fields. Quoted fields may hold separators, quotes and line breaks.
    function parseCsv(text, separator) {
        const rows = [];
        let row = [], field = '', quoted = false;
        for (let i = 0; i < text.length; i++) {
            const ch = text[i];
            if (quoted) {
                if (ch !== '"') field += ch;
                else if (text[i + 1] === '"') { field += '"'; i++; }
                else quoted = false;
            } else if (ch === '"' && field === '') quoted = true;
            else if (ch === separator) { row.push(field); field = ''; }
            else if (ch === '\n') { row.push(field.replace(/\r$/, '')); rows.push(row); row = []; field = ''; }
            else field += ch;
        }
        if (field || row.length) { row.push(field); rows.push(row); }
        return rows;
    }

    // Cards in Scroll Rack are never on SvenskaMagic. Their comment is batch and position: 38A_71, 14A-1_162.
    const IN_SCROLL_RACK = /^.+_\d+$/;
    // "F1", "B3, D1", "D2 A", "P": boxes outside Scroll Rack. Other comments ("EX-/GD+") describe the card.
    const BOX = /^([A-Z]\d( [A-Z]+)?(, ?)?)+$|^[A-Z]$/;

    // Cardmarket's ArticlesInPaidOrders.csv: one section per category, each with its own heading row.
    // Field 3 is the number of copies and field 4 the name, the others are found by heading.
    function parseSoldCards(text) {
        const lines = new Map();
        let singles = false, column = {};
        for (const row of parseCsv(text.replace(/^\ufeff/, ''), ';')) {
            if (row[1] === 'Product ID') {
                singles = /singles/i.test(row[0]);
                column = Object.fromEntries(row.map((heading, i) => [heading.trim(), i]));
                continue;
            }
            const quantity = Number(row[2]);
            if (!singles || !(quantity > 0)) continue;
            const at = heading => (row[column[heading]] ?? '').trim();
            const line = {
                quantity, name: row[3].trim(), expansion: at('Expansion'), comment: at('Comments'),
                condition: at('Condition'), number: at('Collector Number'), language: at('Language'),
                foil: at('isFoil') === 'true', signed: at('isSigned') === 'true', orderId: at('Order ID'),
            };
            line.key = [line.orderId, row[1], line.condition, line.language, line.foil, line.signed, line.comment].join('|');
            line.scanned = IN_SCROLL_RACK.test(line.comment);
            const same = lines.get(line.key);
            if (same) same.quantity += quantity;
            else lines.set(line.key, line);
        }
        return [...lines.values()];
    }

    // Rows in SvenskaMagic's "Ändra din have" page. The set select reads "Tarkir: Dragonstorm (v. 274)"
    // where v. is the collector number; cards with one printing have plain text instead of a select.
    function readHaveRows(doc) {
        return Array.from(doc.querySelectorAll('input[name^="hid["]')).map(hidden => {
            const id = hidden.value;
            const field = name => doc.querySelector(`[name="${name}[${id}]"]`);
            const cells = field('delete')?.closest('tr')?.cells;
            if (!cells) return null;
            const select = field('edit_kortid');
            const set = (select?.tagName === 'SELECT' ? select.selectedOptions[0]?.textContent : cells[2].textContent)
                ?.replace(/\s+/g, ' ').trim() ?? '';
            const version = set.match(/ \(v\. ?(\w+)\)$/);
            return {
                id, name: cells[1].textContent.replace(/\s+/g, ' ').trim(),
                expansion: version ? set.slice(0, version.index) : set, number: version?.[1] ?? '',
                condition: field('edit_skick')?.value ?? '', language: field('edit_sprak')?.value ?? '',
                foil: !!field('edit_foil')?.checked, signed: !!field('edit_sign')?.checked,
                trade: !!field('edit_byte')?.checked, sell: !!field('edit_salu')?.checked,
                hidden: !!field('edit_dold')?.checked, price: field('edit_pris')?.value ?? '',
                currency: field('edit_lang_id')?.selectedOptions?.[0]?.textContent.trim() || 'SEK',
                comment: field('edit_komm')?.value ?? '', image: field('edit_url')?.value ?? '',
                quantity: Number(field('edit_antal')?.value) || 1,
            };
        }).filter(Boolean);
    }

    // Steps between the two gradings. SvenskaMagic's "n/a" counts as far off.
    function conditionSteps(line, row) {
        const [sold, listed] = [SCALE.indexOf(CONDITIONS[line.condition]), SCALE.indexOf(row.condition)];
        return sold < 0 || listed < 0 ? SCALE.length : Math.abs(sold - listed);
    }

    // What differs between a sold card and a row in the list. Empty = same card and condition.
    function differences(line, row) {
        const out = [];
        if (setKey(line.expansion) !== setKey(row.expansion)) out.push('utgåva');
        else if (row.number && row.number.replace(/^0+/, '') !== line.number.replace(/^0+/, '')) out.push('nummer');
        else if (!row.number && /\(V\.\d+\)/.test(line.name)) out.push('nummer');
        if (line.foil !== row.foil) out.push('foil');
        if (line.signed !== row.signed) out.push('signerat');
        if (LANGUAGES[line.language] !== row.language) out.push('språk');
        if (CONDITIONS[line.condition] !== row.condition) out.push('skick');
        return out;
    }

    // Identical copies in the list become one choice, the best choice first. A row holding
    // several copies can't be removed without taking them all, so those are left alone.
    // Other sets are only offered when the sold card's set is unknown here, which can mean
    // that SET_ALIASES lacks a name. sets = knownSets().
    function choicesFor(line, rows, sets) {
        const groups = new Map();
        const set = baseSet(line.expansion);
        for (const row of rows) {
            if (row.quantity !== 1 || cardKey(row.name) !== cardKey(line.name)) continue;
            if (sets.has(set) && baseSet(row.expansion) !== set) continue;
            const key = [row.expansion, row.number, row.condition, row.language, row.foil, row.signed].join('|');
            if (!groups.has(key)) groups.set(key, {key, row, rows: [], differs: differences(line, row)});
            groups.get(key).rows.push(row);
        }
        const weight = {utgåva: 100, foil: 50, signerat: 50, nummer: 20, språk: 10};
        const cost = choice => choice.differs.reduce((sum, d) => sum + (weight[d] ?? conditionSteps(line, choice.row)), 0);
        const choices = [...groups.values()].sort((a, b) => cost(a) - cost(b));
        // Cheapest first: identical copies with different prices, and buyers take the cheapest.
        for (const choice of choices) choice.rows.sort((a, b) => Number(a.price) - Number(b.price));
        // The same card is often graded one step differently on the two sites, so a cost of 1 is still sure.
        // Two choices that fit equally well (borderless and showcase, say) are not.
        choices.sure = choices.length > 0 && cost(choices[0]) <= 1 && !(choices[1] && cost(choices[1]) === cost(choices[0]));
        return choices;
    }

    const readStore = (key, fallback) => JSON.parse(localStorage.getItem(key) ?? 'null') ?? fallback;
    const writeStore = (key, value) => localStorage.setItem(key, JSON.stringify(value));

    async function svmFetch(url, options) {
        const res = await fetch(url, {credentials: 'same-origin', ...options});
        if (!res.ok) throw new Error(`SvenskaMagic svarade ${res.status}.`);
        return res;
    }

    // The search page for one card name. Throws when the page isn't the list (logged out, changed site).
    async function haveSearch(name) {
        const html = await (await svmFetch(SVM_SEARCH + encodeURIComponent(name))).text();
        const doc = new DOMParser().parseFromString(html, 'text/html');
        if (!/Antal kort:/.test(doc.body.textContent)) {
            throw new Error('Kunde inte läsa din have-lista. Är du inloggad på SvenskaMagic?');
        }
        return doc;
    }

    // baseSet() of every set SvenskaMagic knows, from the set filter on the search page.
    function knownSets(doc) {
        const options = doc.querySelectorAll('form select[name="expansion"] option');
        return new Set(Array.from(options).map(option => baseSet(option.textContent.trim())));
    }

    // Removes the given rows the way the form does when the bin is ticked and Spara is pressed.
    // Returns the rows that are gone afterwards.
    async function removeRows(name, rows) {
        const doc = await haveSearch(name);
        const current = new Map(readHaveRows(doc).map(row => [row.id, row]));
        const same = row => {
            const now = current.get(row.id);
            return now && now.name === row.name && now.expansion === row.expansion && now.quantity === 1;
        };
        const targets = rows.filter(same);
        if (!targets.length) return [];
        const form = doc.querySelector('input[name="action"][value="update_have"]')?.form;
        if (!form) throw new Error('Hittar inte formuläret på SvenskaMagic. Sidan kan ha gjorts om.');
        const ids = new Set(targets.map(row => row.id));
        const body = new URLSearchParams();
        for (const [field, value] of new FormData(form)) {
            const id = field.match(/\[(\d+)\]$/)?.[1];
            if (!id || ids.has(id)) body.append(field, value);
        }
        for (const id of ids) {
            body.set(`update[${id}]`, 'true');
            body.set(`delete[${id}]`, 'on');
        }
        let failed = null;
        try {
            await svmFetch(new URL(form.getAttribute('action'), location.href), {method: 'POST', body});
        } catch (err) {
            failed = err; // SvenskaMagic may still have removed them, so look before giving up
        }
        try {
            const left = new Set(readHaveRows(await haveSearch(name)).map(row => row.id));
            return targets.filter(row => !left.has(row.id));
        } catch (err) {
            if (failed) throw failed;
            // Sent but not checked: count them as gone, otherwise the next run could take more copies.
            console.warn('[svm-sold] Could not check the removal', err);
            return targets;
        }
    }

    // Same columns as SvenskaMagic's export. An empty SVM ID makes the import add the card again.
    function removedCsv(log) {
        const yesNo = value => (value ? 'Ja' : 'Nej');
        const quote = value => (/[",\n]/.test(value) ? `"${String(value).replace(/"/g, '""')}"` : value);
        return [
            ['SVM ID', 'Antal', 'Namn', 'Exp', 'Skick', 'Språk', 'Signerad', 'Foil', 'För Byte', 'För Sälj', 'Dold',
                'Pris', 'Valuta', 'Kommentar', 'Bild'],
            ...log.map(({row}) => ['', 1, row.name.replace(/ v\. ?\w+$/, ''), row.expansion, row.condition, row.language,
                yesNo(row.signed), yesNo(row.foil), yesNo(row.trade), yesNo(row.sell), yesNo(row.hidden),
                row.price, row.currency, row.comment, row.image]),
        ].map(fields => fields.map(quote).join(',')).join('\r\n');
    }

    function element(tag, props = {}, ...children) {
        const node = Object.assign(document.createElement(tag), props);
        node.append(...children);
        return node;
    }

    function injectSoldPanel() {
        if (new URLSearchParams(location.search).get('what') !== 'havewant') return;
        const heading = Array.from(document.querySelectorAll('h1')).find(h => /have\/want/i.test(h.textContent));
        if (!heading || document.getElementById(SOLD_ID)) return;

        const file = element('input', {type: 'file', accept: '.csv', hidden: true});
        const pick = element('button', {type: 'button', className: 'btn btn-primary btn-sm', textContent: 'Välj orderfil'});
        const undo = element('button', {type: 'button', className: 'btn btn-outline-secondary btn-sm', textContent: 'Spara borttagna som CSV'});
        const status = element('div', {role: 'status'});
        const result = element('div');
        status.style.cssText = 'margin-top:8px;font-weight:600;';
        const panel = element('section', {id: SOLD_ID},
            element('h2', {textContent: 'Ta bort sålda från Cardmarket', style: 'font-size:18px;margin:0 0 4px;'}),
            element('p', {
                textContent: 'Välj ArticlesInPaidOrders.csv från Cardmarket. Inget tas bort förrän du har sett listan och godkänt den.',
                style: 'margin:0 0 8px;',
            }),
            element('div', {style: 'display:flex;gap:8px;flex-wrap:wrap;'}, pick, undo, file), status, result);
        panel.style.cssText = 'margin:12px 0 20px;padding:14px;border:1px solid #b8c7d9;border-radius:8px;background:#f5f9ff;';
        heading.parentElement.insertBefore(panel, heading.nextElementSibling?.nextElementSibling ?? null);

        const report = text => { status.textContent = text; };
        const showUndo = () => { undo.hidden = !readStore(SOLD_LOG, []).length; };
        showUndo();
        undo.onclick = () => {
            const url = URL.createObjectURL(new Blob(['\ufeff' + removedCsv(readStore(SOLD_LOG, []))], {type: 'text/csv'}));
            element('a', {href: url, download: 'borttagna-fran-svenskamagic.csv'}).click();
            setTimeout(() => URL.revokeObjectURL(url), 10000);
        };
        pick.onclick = () => file.click();
        file.onchange = async () => {
            const chosen = file.files[0];
            file.value = '';
            if (!chosen) return;
            pick.disabled = true;
            result.replaceChildren();
            try {
                await matchFile(await chosen.text());
            } catch (err) {
                console.error('[svm-sold]', err);
                report(err.message);
            }
            pick.disabled = false;
        };

        async function matchFile(text) {
            const handled = readStore(SOLD_HANDLED, {});
            const all = parseSoldCards(text);
            if (!all.length) throw new Error('Hittade inga kort. Är det filen ArticlesInPaidOrders från Cardmarket?');
            // Cardmarket merges identical copies and shows one comment, which only says that the first
            // copy is in Scroll Rack. The others may not be, so they are listed but never ticked.
            const outside = all.map(line => ({...line, quantity: line.quantity - (line.scanned ? 1 : 0)}))
                .filter(line => line.quantity > 0);
            const lines = outside.map(line => ({...line, quantity: line.quantity - (handled[line.key] ?? 0)}))
                .filter(line => line.quantity > 0);
            const skipped = {scanned: all.length - outside.length, done: outside.length - lines.length};
            if (!lines.length) return report('Inget att ta bort: korten ligger i Scroll Rack eller är redan borttagna.');
            const wanted = [...new Map(lines.map(line => [cardKey(line.name), frontName(line.name)])).values()];
            const rows = [];
            let sets = null;
            for (let i = 0; i < wanted.length; i += 3) {
                report(`Letar upp korten på SvenskaMagic: ${i} av ${wanted.length}`);
                const docs = await Promise.all(wanted.slice(i, i + 3).map(haveSearch));
                sets ??= knownSets(docs[0]);
                rows.push(...docs.flatMap(readHaveRows));
            }
            // A search for "Lightning Helix" can also show up in the one for "Helix".
            showChoices(lines, sets, [...new Map(rows.map(row => [row.id, row])).values()], skipped);
        }

        function showChoices(lines, sets, rows, skipped) {
            const button = element('button', {type: 'button', className: 'btn btn-danger'});
            const body = element('tbody');
            const note = element('p', {style: 'margin:8px 0;color:#8a5200;font-weight:600;'});
            const missing = [];
            const entries = [];
            for (const line of lines) {
                const choices = choicesFor(line, rows, sets);
                if (!choices.length) {
                    const several = rows.some(row => row.quantity > 1 && cardKey(row.name) === cardKey(line.name));
                    missing.push(`${line.quantity} ${line.name} (${line.expansion}${several ? ', ligger flera på en rad: ändra antalet själv' : ''})`);
                    continue;
                }
                const select = element('select', {className: 'form-control form-control-sm'}, new Option('Ta inte bort', ''));
                choices.forEach((choice, i) => {
                    const {row, differs} = choice;
                    const facts = [row.expansion + (row.number ? ` nr ${row.number}` : ''), row.condition, row.language,
                        row.foil && 'foil', row.signed && 'signerat', `${choice.rows[0].price} kr`, `${choice.rows.length} st`];
                    select.add(new Option(facts.filter(Boolean).join(' · ')
                        + (differs.length ? ` (annat: ${differs.join(', ')})` : ''), String(i)));
                });
                const facts = [line.expansion, line.number && `nr ${line.number}`, line.condition, line.language,
                    line.foil && 'foil', line.signed && 'signerat', line.scanned ? `ett ex till ligger på ${line.comment}` : line.comment && `”${line.comment}”`];
                const state = element('td', {style: 'white-space:nowrap;'});
                const tr = element('tr', {},
                    element('td', {textContent: `${line.quantity} st`, style: 'white-space:nowrap;'}),
                    element('td', {}, element('strong', {textContent: line.name}), element('br'),
                        element('small', {textContent: facts.filter(Boolean).join(' · ')})),
                    element('td', {}, select), state);
                const entry = {line, choices, select, state, tr};
                select.onchange = () => { entry.touched = true; refresh(); };
                entries.push(entry);
            }
            const ticked = ({line, choices}) => choices.sure && !line.scanned && !BOX.test(line.comment);
            // Those to decide on come first, so they are not missed below a long list.
            entries.sort((a, b) => ticked(a) - ticked(b));
            body.append(...entries.map(entry => entry.tr));

            // Rows each entry will remove. Two order lines never get the same copy.
            function plan() {
                const taken = new Set();
                for (const entry of entries) {
                    const choice = entry.done || entry.select.value === '' ? null : entry.choices[Number(entry.select.value)];
                    entry.rows = (choice?.rows ?? []).filter(row => !taken.has(row.id)).slice(0, entry.line.quantity);
                    entry.rows.forEach(row => taken.add(row.id));
                }
                return taken.size;
            }

            function refresh() {
                for (const entry of entries) {
                    if (entry.done || entry.touched) continue;
                    entry.select.value = ticked(entry) ? '0' : '';
                }
                const count = plan();
                for (const entry of entries) {
                    if (entry.done) continue;
                    const skipped = entry.select.value === '';
                    const other = !skipped && entry.choices[Number(entry.select.value)].differs.length > 0;
                    entry.state.textContent = skipped ? (entry.touched ? '' : 'Välj själv')
                        : entry.rows.length < entry.line.quantity ? `Bara ${entry.rows.length} av ${entry.line.quantity} finns`
                        : other ? `Annat ${entry.choices[Number(entry.select.value)].differs.join(', ')}` : '';
                    entry.state.style.color = '#b26a00';
                    entry.tr.style.background = !skipped || entry.touched ? '' : '#fff4dc';
                }
                const open = entries.filter(entry => !entry.done && !entry.touched && entry.select.value === '').length;
                note.textContent = open ? `${open} rader är inte säkra träffar och tas inte bort om du inte väljer ett kort i listan.` : '';
                button.textContent = `Ta bort ${count} kort från SvenskaMagic`;
                button.disabled = !count;
            }

            button.onclick = async () => {
                const count = plan();
                const left = entries.filter(entry => !entry.touched && entry.select.value === '').length;
                if (!confirm(`Ta bort ${count} kort från din have-lista på SvenskaMagic?`
                    + (left ? `\n\n${left} osäkra rader lämnas kvar.` : ''))) return;
                button.disabled = pick.disabled = true;
                entries.forEach(entry => { entry.select.disabled = true; });
                const work = entries.filter(entry => entry.rows.length);
                let removed = 0;
                let problem = '';
                for (const entry of work) {
                    report(`Tar bort: ${removed} av ${count}`);
                    entry.state.textContent = 'Tar bort …';
                    let gone = [];
                    try {
                        gone = await removeRows(frontName(entry.rows[0].name), entry.rows);
                    } catch (err) {
                        console.error('[svm-sold]', err);
                        problem = err.message;
                    }
                    if (gone.length) {
                        const handled = readStore(SOLD_HANDLED, {});
                        handled[entry.line.key] = (handled[entry.line.key] ?? 0) + gone.length;
                        writeStore(SOLD_HANDLED, handled);
                        const when = new Date().toISOString();
                        writeStore(SOLD_LOG, [...readStore(SOLD_LOG, []), ...gone.map(row => ({when, order: entry.line.orderId, row}))].slice(-1000));
                        removed += gone.length;
                    }
                    entry.done = true;
                    entry.state.textContent = gone.length === entry.line.quantity ? 'Borttaget ✓' : `${gone.length} av ${entry.line.quantity} borttagna`;
                    entry.state.style.color = gone.length === entry.rows.length ? '#2e7d32' : '#c62828';
                    if (problem) break; // e.g. logged out: the rest would fail the same way
                }
                pick.disabled = false;
                button.hidden = true;
                showUndo();
                report(`${removed} av ${count} kort borttagna.${problem ? ` Stoppade: ${problem}` : ''}`
                    + (removed < count ? ' Välj filen igen för att ta resten.' : '')
                    + (left ? ` ${left} osäkra rader lämnades kvar.` : ''));
            };

            report([`${entries.length} av ${lines.length} sålda rader finns på SvenskaMagic.`,
                skipped.scanned && `Hoppade över ${skipped.scanned} som ligger i Scroll Rack.`,
                skipped.done && `${skipped.done} togs bort tidigare.`].filter(Boolean).join(' '));
            result.replaceChildren(note,
                element('table', {className: 'table table-sm', style: 'background:#fff;'}, body), button);
            if (missing.length) {
                result.append(element('details', {style: 'margin-top:10px;'},
                    element('summary', {textContent: `Hittades inte på SvenskaMagic (${missing.length})`}),
                    missing.join(', ')));
            }
            refresh();
        }
    }

    const injectSvm = () => { injectSvmButton(); injectSoldPanel(); };
    const injectCardmarket = () => { injectButton(); injectShopButton(); };
    const inject = location.hostname.endsWith('svenskamagic.com') ? injectSvm : injectCardmarket;
    inject();
    const observer = new MutationObserver(inject);
    observer.observe(document.body, {childList: true, subtree: true});
})();
