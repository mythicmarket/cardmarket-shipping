# Cardmarket Shipping

Skriver ut PostNord-fraktsedlar direkt från Cardmarkets ordersidor. Fork av `nilssonjn/postnord-cm-shipping` (Jens Nilsson), övertagen av Mythic Market 2026-12-13 med Jens godkännande. `upstream` pekar på Jens repo.

## Delar

- **Server** (Spring Boot, Java 25, Maven-wrapper): lyssnar på `localhost:8081`, `POST /api/labels/generate`. Bygger en EDI-instruktion (`PostNordPayloadBuilder`), hämtar ZPL från PostNords shipment v3-API (`PostNordService`) och skickar ZPL till Zebra-skrivaren via TCP (`PrinterService`).
- **Userscript** `cardmarket-postnord-label.user.js` (Tampermonkey): lägger en knapp på `cardmarket.com/*/Orders/*`, läser adress och vikt ur sidan och postar till servern.
- **Spårningsnummer**: `TrackingNumberExtractor` plockar item id ur PostNords svar (`labelPrintout[].itemIds` → `bookingResponse` → S10-nummer i ZPL:en) och servern skickar det i headern `X-Tracking-Number`. Userscriptet fyller i Cardmarkets "Tracking Code"-ruta (formuläret `Shipment_SetTrackingNumber`) och trycker på "Provide Tracking Number" (sedan 1.12), utom när rutan redan har samma nummer.
- **Säkerhetsdeklaration** (sedan 1.3.0): för brev till andra EU-länder lägger `SafetyDeclarationAppender` PostNords säkerhetsdeklaration (nedre delen av CN22: intyg om inget farligt gods, förifyllt datum, rad för namnteckning) under fraktsedeln mellan två klipplinjer och förlänger `^LL` från 592 till 912 punkter (ca 114 mm). Kräver etiketter som är minst så långa. Stängs av med `SAFETY_DECLARATION_ENABLED=false` i `.env`. Sverige och länder utanför EU får ingen deklaration.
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
