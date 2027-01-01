# Nyheter

Avsnittet för den version som släpps visas i programmet när uppdateringen finns. Skriv det för den som använder programmet.

## 2.2.0

- Ny flik eLIN: varje ospårat brev räknas på rätt rad (inrikes, EU, Europa utanför EU, utanför Europa) och i rätt viktklass när du trycker på Generate Label. Spårade brev och rek räknas inte.
- När du är klar trycker du på "Skapa eLIN-fil" och importerar filen i eLIN. Du slipper fylla i antalen för hand.
- Viktklassen föreslås efter antalet kort och går att ändra ovanför knappen på ordern eller i fliken. Kräver userscript 1.25.
- En order som skrivs ut två gånger räknas som ett brev.
- Fyll i kontaktperson och inlämningsställe för eLIN under Inställningar innan första filen.

## 2.1.5

- Ordrar med fraktsättet "Postpaket utrikes" skrivs ut som spårat brev (Tracked Letter). Förut kände programmet inte igen fraktsättet.
- På de ordrarna väljer du brev eller låda ovanför knappen, och vikten fylls i efter antalet kort. Kräver userscript 1.24.

## 2.1.4

- Ordrar med fraktsättet "Insured Letter (1:a-klassbrev Rek)" skrivs ut som rek. Förut kände programmet inte igen fraktsättet.

## 2.1.3

- "c/o" skrivs bara framför köparens extra adressrad när köparen själv har skrivit det. Förut fick alla extrarader det, till exempel "c/o Citofono a sinistra" (porttelefonen till vänster).

## 2.1.2

- Ordrar där köparen valt DHL (DHL Package size S) skrivs ut som rek med PostNord. Förut nekade PostNord bokningen.
- På de ordrarna väljer du brev eller låda ovanför knappen. Vikten fylls i efter antalet kort och emballaget, och går att ändra, eftersom rekportot beror på vikten. Kräver userscript 1.18.

## 2.1.1

- Köparens extra adressrad (c/o, företag, lägenhets- eller rumsnummer) skrivs på en egen rad mellan namnet och gatan, med "c/o" framför. Förut klistrades den ihop med gatan, till exempel "Musterstraße 1 505".

## 2.1.0

- Ny flik Skanningar: programmet hittar bilderna skannern sparat, du väljer serie och skick, och Scroll Rack öppnas och börjar läsa korten. Ingen zip och inget formulär.
- Namnet i skannerprogrammet spelar ingen roll längre. Nästa serie föreslås av sig själv.
- När Scroll Rack har tagit emot batchen flyttas bilderna till undermappen Skickade, så att mappen är tom inför nästa skanning.
- Välj en gång vilken webbläsare Scroll Rack ska öppnas i. Första gången frågar webbläsaren om Scroll Rack får ansluta till program på datorn: svara Tillåt.

## 2.0.0

- Eget fönster och en ikon vid klockan istället för det svarta konsolfönstret.
- Lista över de senaste etiketterna, med omutskrift utan ny bokning.
- Inställningar, skrivare och namnteckning ändras i programmet.
- Nya versioner installeras med en knapp.
- Programmet går bara att nå från den egna datorn, inte från nätverket.
