// ==UserScript==
// @name         Cardmarket → PostNord Label
// @namespace    http://tampermonkey.net/
// @version      1.15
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
    const BACKEND_URL = 'http://localhost:8081/api/labels/generate';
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
    };
    // Covers most European formats not listed above: an optional 1-2 letter
    // prefix, optional dash, 3-5 digits, optional 1-2 letter suffix, with no
    // internal space (countries whose code contains a space, e.g. Sweden,
    // Netherlands, need their own explicit entry above).
    const DEFAULT_ZIP_PATTERN = /^([A-Za-z]{0,2}-?\d{3,5}[A-Za-z]{0,2})\s+(.+)$/;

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
        const shippingDd = Array.from(document.querySelectorAll('dt'))
            .find(el => el.textContent.trim() === 'Shipping Method:')
            ?.nextElementSibling;
        const rawService = shippingDd
            ?.querySelector('span:not([data-bs-toggle]):not(.ms-1)')
            ?.textContent?.trim() ?? '';
        // The "(max. Ng)" hint lives in its own sibling span (class "ms-1 text-muted"),
        // not inside the service-name span above.
        const rawWeightText = shippingDd?.querySelector('span.ms-1')?.textContent?.trim() ?? '';
        const maxWeightMatch = rawWeightText.match(/\(max\.\s*(\d+)g\)/);
        const serviceType = rawService.replace(/\s*\(max\.\s*\d+g\)/, '').trim();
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
        btn.onclick = () => {
            let data;
            try {
                data = extractAddress();
            } catch (err) {
                console.error('[postnord-label]', err);
                alert(err.message);
                return;
            }
            setButtonState(btn, 'loading');
            GM_xmlhttpRequest({
                method: 'POST',
                url: BACKEND_URL,
                headers: {'Content-Type': 'application/json'},
                data: JSON.stringify(data),
                responseType: 'blob',
                onload: (res) => {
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
                        console.error('PostNord label error:', res.status, res.responseText);
                        setButtonState(btn, 'error');
                        alert(`Label generation failed (${res.status}):\n${res.responseText}`);
                    }
                },
                onerror: (err) => {
                    console.error('Backend unreachable:', err);
                    setButtonState(btn, 'error');
                    alert('Could not reach the backend. Is the app running?');
                }
            });
        };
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
                headers: {'Content-Type': 'application/json'},
                data: JSON.stringify(data),
                responseType: 'blob',
                onload: (res) => {
                    if (res.status !== 200) {
                        console.error('PostNord label error:', res.status, res.responseText);
                        setButtonState(btn, 'error');
                        alert(`Label generation failed (${res.status}):\n${res.responseText}`);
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
                    alert('Could not reach the backend. Is the app running?');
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
