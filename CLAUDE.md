# Cardmarket Shipping

Skriver ut PostNord-fraktsedlar direkt från Cardmarkets ordersidor. Fork av `nilssonjn/postnord-cm-shipping` (Jens Nilsson), övertagen av Mythic Market 2026-12-13 med Jens godkännande. `upstream` pekar på Jens repo.

## Delar

- **Server** (Spring Boot, Java 25, Maven-wrapper): lyssnar på `localhost:8081`, `POST /api/labels/generate`. Bygger en EDI-instruktion (`PostNordPayloadBuilder`), hämtar ZPL från PostNords shipment v3-API (`PostNordService`) och skickar ZPL till Zebra-skrivaren via Windows skrivarkö (`PrinterService`).
- **Userscript** `cardmarket-postnord-label.user.js` (Tampermonkey): lägger en knapp på `cardmarket.com/*/Orders/*`, läser adress och vikt ur sidan och postar till servern.
- **SvenskaMagic** (sedan userscript 1.13): samma script lägger en rad med fraktsätt (1:a-klassbrev = alias "Priority Letter", spårbart varubrev), vikt och knapp under motpartens adress på bizsidor (`svenskamagic.com/torget/index.php?what=biz&bizid=…`). Adressen läses ur blocket "<NAMN>'S ADRESS" (namn, gata, postnr ort, alltid Sverige), order-id blir `svm-<bizid>`. SvenskaMagic har ingen spårningsruta: numret visas bredvid knappen och kopieras till urklipp.
- **Spårningsnummer**: `TrackingNumberExtractor` plockar item id ur PostNords svar (`labelPrintout[].itemIds` → `bookingResponse` → S10-nummer i ZPL:en) och servern skickar det i headern `X-Tracking-Number`. Userscriptet fyller i Cardmarkets "Tracking Code"-ruta (formuläret `Shipment_SetTrackingNumber`) och trycker på "Provide Tracking Number" (sedan 1.12), utom när rutan redan har samma nummer.
- **Säkerhetsdeklaration** (sedan 1.3.0): för brev till andra EU-länder lägger `SafetyDeclarationAppender` PostNords säkerhetsdeklaration (nedre delen av CN22: intyg om inget farligt gods, dagens datum vid utskrift, namnteckning) mellan två klipplinjer längst ner på etiketten och förlänger `^LL`. Sedan 1.4.0 placeras den mot etikettens nederkant (`LABEL_LENGTH_MM`, standard 190) och namnteckningen skrivs ut från `signature.png` bredvid exe-filen (`SIGNATURE_IMAGE`; beskärs och skalas av `ZplImage`, läses vid varje etikett av `SignatureImage`, saknas den blir raden tom). Signaturbilden checkas aldrig in. Av med `SAFETY_DECLARATION_ENABLED=false`. Sverige får ingen deklaration, länder utanför EU får CN22.
- **Tulldeklaration CN22** (sedan 1.5.0, userscript 1.16): på ordrar som lämnar EU:s tullområde visar userscriptet en ifylld ruta (antal och varuvärde från sidan, HS 950440, uppskattad vikt, Cardmarkets VOEC-/momsnummer när sidan har en "Vat:"-ruta, tryckland som väljs första gången och sedan minns). Uppgifterna skickas som `customs` i anropet, `PostNordPayloadBuilder` lägger dem som `customsDeclarationCN22` i bokningen och PostNord svarar med CN22 som en egen etikett. `CustomsFormMerger` flyttar den till nedre delen av samma etikett och lägger på datum och namnteckning. Kräver `SENDER_EORI` i `.env`. Utan `customs` nekar servern bokningar till länder utanför EU.
  - PostNords regler: `voec` (Norge) är 7 siffror som börjar på 2 eller 3, `hmrc` gäller Storbritannien, Schweiz skickas som `references`. Bara VOEC skrivs ut av PostNord, därför har vi en egen momsrad. USA kräver värde i USD (stöds inte, Cardmarket säljer inte dit).
  - Schemat är läst ur `PrimePack-AB/karrio-postnord` på GitHub, PostNords egen dokumentation kräver inloggning.
- **Fönstret** (sedan 2.0): `src/main/resources/static` (HTML, CSS och JS utan ramverk), visas i Edge i appläge (`AppWindow`) på `localhost:8081`. Pratar med `AppController` (`/api/app/…`) och frågar efter läget varannan sekund. `TrayMenu` är ikonen vid klockan, `Launcher` startar och ser till att bara ett program kör.
- **Datamappen** `%APPDATA%\CardmarketShipping`: `.env` (inställningar och hemligheter, checkas aldrig in), `signature.png`, `historik.json`, `etiketter\` (ZPL för omutskrift, rensas efter 30 dagar), `logs\`, `uppdatering\`, `fonster\` (Edge-profil). Uppdateringar rör den aldrig. Första starten kopierar `.env` och `signature.png` från den gamla mappen (`LegacyImport`).
- **Inställningar**: ändras i fönstret (`SettingsService`) och gäller direkt. Standardvärden, tjänstekoder och alias från Cardmarkets fraktnamn till PostNord-kod ligger i `src/main/resources/application.yaml`.
- **Säkerhet**: servern lyssnar bara på 127.0.0.1. `LocalOnlyFilter` kräver rubriken `X-Cardmarket-Shipping` för allt som ändrar något under `/api/app/`. API-nyckeln skickas aldrig till gränssnittet.

## Release

1. Höj `<version>` i `pom.xml` och skriv avsnittet `## X.Y.Z` i `NYHETER.md` (texten visas i programmet). Höj `@version` i userscriptet om det ändrats.
2. Slå ihop till `main` och tagga `vX.Y.Z`. `build-windows.yml` bygger `CardmarketShipping-X.Y.Z.msi`, provinstallerar den (installera, starta, uppdatera till en provversion, avinstallera) och skapar releasen om allt gick bra.
3. Programmet kollar var fjärde timme (`UpdateService`) och visar "Uppdatera nu". Filen kontrolleras mot GitHubs SHA-256 innan den körs.
4. Userscriptet hämtas av Tampermonkey från `main`. Det skickar sin version i `X-Userscript-Version`, och programmet säger till när det är gammalt. Ändras userscriptet tillsammans med servern ska de slås ihop samtidigt.

`--win-upgrade-uuid` i `packaging/bygg.ps1` får aldrig ändras, då installeras nya versioner bredvid den gamla. Versioner före 2.0 var en zip-mapp och kan inte uppdatera sig till 2.0, den installeras för hand en gång.

Workflowen går att köra för en gren med `gh workflow run build-windows.yml --ref <gren>`, det ger en installationsfil och skärmbild som artefakter men ingen release. `test.yml` kör enhetstesterna vid varje push.

## Testa

Slå på Testläge och/eller av Skriv ut direkt under Inställningar (`POSTNORD_TEST_MODE`, `PRINTER_ENABLED` i `.env`) för att prova utan riktiga bokningar eller utskrifter. Det finns ingen dev-nyckel, bara live-nyckeln. Testflaggan skickas med i EDI-anropet (`PostNordPayloadBuilder`), så PostNord validerar utan att boka även med live-nyckeln.

Vid utveckling: `-Dapp.data-dir=<mapp>` ger egna inställningar och `--headless` startar bara servern, utan ikon och fönster. `-Dserver.port` byter port.
