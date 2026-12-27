// ==UserScript==
// @name         Cardmarket → PostNord Label
// @namespace    http://tampermonkey.net/
// @version      1.19
// @updateURL    https://raw.githubusercontent.com/mythicmarket/cardmarket-shipping/main/cardmarket-postnord-label.user.js
// @downloadURL  https://raw.githubusercontent.com/mythicmarket/cardmarket-shipping/main/cardmarket-postnord-label.user.js
// @match        https://www.cardmarket.com/*/Orders/*
// @match        https://www.svenskamagic.com/torget/index.php*
// @match        https://svenskamagic.com/torget/index.php*
// @grant        GM_xmlhttpRequest
// @connect      localhost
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
        'Latvia': /^(LV-?\d{4})\s+(.+)$/i,
        'Lithuania': /^(LT-?\d{5})\s+(.+)$/i,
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
        // The "(max. Ng)" hint lives in its own sibling span (class "ms-1 text-muted"),
        // not inside the service-name span above.
        const rawWeightText = shippingMethodCell()?.querySelector('span.ms-1')?.textContent?.trim() ?? '';
        const maxWeightMatch = rawWeightText.match(/\(max\.\s*(\d+)g\)/);
        const serviceType = shippingService();
        const weightGrams = maxWeightMatch ? parseInt(maxWeightMatch[1], 10) : DEFAULT_WEIGHT_GRAMS;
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
    // method's maximum (2000 g for DHL, 200 g for Tracked Letter), so the weight is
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
        addressBlock.appendChild(btn);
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

    const inject = location.hostname.endsWith('svenskamagic.com') ? injectSvmButton : injectButton;
    inject();
    const observer = new MutationObserver(inject);
    observer.observe(document.body, {childList: true, subtree: true});
})();
