# Cardmarket Shipping

Skriver ut PostNord-fraktsedlar direkt från Cardmarkets ordersidor. Fork av `nilssonjn/postnord-cm-shipping` (Jens Nilsson), övertagen av Mythic Market 2026-12-13 med Jens godkännande. `upstream` pekar på Jens repo.

## Delar

- **Server** (Spring Boot, Java 25, Maven-wrapper): lyssnar på `localhost:8081`, `POST /api/labels/generate`. Bygger en EDI-instruktion (`PostNordPayloadBuilder`), hämtar ZPL från PostNords shipment v3-API (`PostNordService`) och skickar ZPL till Zebra-skrivaren via TCP (`PrinterService`).
- **Userscript** `cardmarket-postnord-label.user.js` (Tampermonkey): lägger en knapp på `cardmarket.com/*/Orders/*`, läser adress och vikt ur sidan och postar till servern.
- **SvenskaMagic** (sedan userscript 1.13): samma script lägger en rad med fraktsätt (1:a-klassbrev = alias "Priority Letter", spårbart varubrev), vikt och knapp under motpartens adress på bizsidor (`svenskamagic.com/torget/index.php?what=biz&bizid=…`). Adressen läses ur blocket "<NAMN>'S ADRESS" (namn, gata, postnr ort, alltid Sverige), order-id blir `svm-<bizid>`. SvenskaMagic har ingen spårningsruta: numret visas bredvid knappen och kopieras till urklipp.
- **Spårningsnummer**: `TrackingNumberExtractor` plockar item id ur PostNords svar (`labelPrintout[].itemIds` → `bookingResponse` → S10-nummer i ZPL:en) och servern skickar det i headern `X-Tracking-Number`. Userscriptet fyller i Cardmarkets "Tracking Code"-ruta (formuläret `Shipment_SetTrackingNumber`) och trycker på "Provide Tracking Number" (sedan 1.12), utom när rutan redan har samma nummer.
- **Säkerhetsdeklaration** (sedan 1.3.0): för brev till andra EU-länder lägger `SafetyDeclarationAppender` PostNords säkerhetsdeklaration (nedre delen av CN22: intyg om inget farligt gods, dagens datum vid utskrift, namnteckning) mellan två klipplinjer längst ner på etiketten och förlänger `^LL`. Sedan 1.4.0 placeras den mot etikettens nederkant (`LABEL_LENGTH_MM`, standard 190) och namnteckningen skrivs ut från `signature.png` bredvid exe-filen (`SIGNATURE_IMAGE`; beskärs och skalas av `ZplImage`, läses vid varje etikett av `SignatureImage`, saknas den blir raden tom). Signaturbilden checkas aldrig in. Av med `SAFETY_DECLARATION_ENABLED=false`. Sverige får ingen deklaration, länder utanför EU får CN22.
- **Tulldeklaration CN22** (sedan 1.5.0, userscript 1.16): på ordrar som lämnar EU:s tullområde visar userscriptet en ifylld ruta (antal och varuvärde från sidan, HS 950440, uppskattad vikt, Cardmarkets VOEC-/momsnummer när sidan har en "Vat:"-ruta, tryckland som väljs första gången och sedan minns). Uppgifterna skickas som `customs` i anropet, `PostNordPayloadBuilder` lägger dem som `customsDeclarationCN22` i bokningen och PostNord svarar med CN22 som en egen etikett. `CustomsFormMerger` flyttar den till nedre delen av samma etikett och lägger på datum och namnteckning. Kräver `SENDER_EORI` i `.env`. Utan `customs` nekar servern bokningar till länder utanför EU.
  - PostNords regler: `voec` (Norge) är 7 siffror som börjar på 2 eller 3, `hmrc` gäller Storbritannien, Schweiz skickas som `references`. Bara VOEC skrivs ut av PostNord, därför har vi en egen momsrad. USA kräver värde i USD (stöds inte, Cardmarket säljer inte dit).
  - Schemat är läst ur `PrimePack-AB/karrio-postnord` på GitHub, PostNords egen dokumentation kräver inloggning.
- **Inställningar**: `src/main/resources/application.yaml` (tjänstekoder och alias från Cardmarkets fraktnamn till PostNord-kod). Hemligheter läses från `.env` bredvid exe-filen och checkas aldrig in.

## Installerat hos Johan

`C:\Users\johan\Downloads\CardmarketShipping\` (jpackage-app med egen runtime, `.env` och `logs\`). Loggen visar okända fraktnamn och fel.

## Release

1. Höj `<version>` i `pom.xml` (och `@version` i userscriptet om det ändrats).
2. Committa, pusha och tagga `vX.Y.Z`. GitHub Actions (`build-windows.yml`) bygger `CardmarketShipping-windows.zip` och skapar releasen.
3. Programmet frågar efter uppdatering vid start (`UpdateService`, läser senaste releasen i `app.github-repo`). Tampermonkey hämtar userscriptet från `main`.

Manuell körning av workflowen (workflow_dispatch) bygger bara en artefakt, ingen release. `test.yml` kompilerar och kör enhetstesterna vid varje push (byggworkflowen hoppar över testerna).

## Testa

Sätt `POSTNORD_TEST_MODE=true` och/eller `PRINTER_ENABLED=false` i `.env` för att prova utan riktiga bokningar eller utskrifter. Det finns ingen dev-nyckel, bara live-nyckeln. Testflaggan skickas med i EDI-anropet (`PostNordPayloadBuilder`), så PostNord validerar utan att boka även med live-nyckeln.
