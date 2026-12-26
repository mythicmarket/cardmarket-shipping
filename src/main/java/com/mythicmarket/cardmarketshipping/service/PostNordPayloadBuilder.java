package com.mythicmarket.cardmarketshipping.service;

import com.mythicmarket.cardmarketshipping.config.PostNordConfig;
import com.mythicmarket.cardmarketshipping.dto.CustomsDetails;
import com.mythicmarket.cardmarketshipping.dto.LabelRequest;
import com.mythicmarket.cardmarketshipping.service.payload.EdiInstruction;
import com.mythicmarket.cardmarketshipping.service.payload.EdiInstruction.*;
import com.mythicmarket.cardmarketshipping.util.CountryUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

@Component
@RequiredArgsConstructor
@Slf4j
public class PostNordPayloadBuilder {

    // PostNord requires a consignee phone number for customs/VOEC purposes on these non-EU destinations
    private static final Set<String> PHONE_REQUIRED_COUNTRY_CODES = Set.of("GB", "NO");

    private final PostNordConfig config;

    public EdiInstruction build(LabelRequest labelRequest, PostNordConfig.ServiceEntry serviceEntry) {
        String isoCode = CountryUtil.toIsoCode(labelRequest.countryName());
        double weightKg = labelRequest.weightGrams() / 1000.0;

        if (PHONE_REQUIRED_COUNTRY_CODES.contains(isoCode)
                && (labelRequest.buyerPhone() == null || labelRequest.buyerPhone().isBlank())) {
            log.warn("Missing buyer phone number for orderId={} shipping to {} — PostNord requires it for this destination",
                    labelRequest.orderId(), labelRequest.countryName());
            throw new IllegalArgumentException(
                    "Buyer phone number is required for shipments to " + labelRequest.countryName());
        }

        // SENDER
        Consignor consignor = new Consignor(
                config.getIssuerCode(),
                new PartyIdentification(config.getCustomerNumber(), "160"),
                new PartyDetails(
                        new NameIdentification(config.getSender().getName(), null),
                        null,
                        new Address(
                                List.of(config.getSender().getStreet()),
                                config.getSender().getCity(),
                                config.getSender().getZipCode(),
                                config.getSender().getCountryCode()
                        )
                ));
        // RECIPIENT
        ExtraRow extraRow = ExtraRow.of(labelRequest.optionalStreet());
        Consignee consignee = new Consignee(
                new PartyDetails(
                        new NameIdentification(labelRequest.buyerName(), extraRow.careOf()),
                        new Contact(labelRequest.buyerName(), labelRequest.buyerEmail(), labelRequest.buyerPhone(), null),
                        new Address(
                                Stream.of(labelRequest.street(), extraRow.afterStreet())
                                        .filter(s -> s != null && !s.isBlank())
                                        .toList(),
                                labelRequest.city(),
                                labelRequest.postalCode(),
                                isoCode)
                )
        );

        List<String> addons = serviceEntry.getAddon() != null && !serviceEntry.getAddon().isBlank()
                ? List.of(serviceEntry.getAddon())
                : null;

        Shipment shipment = new Shipment(
                new Parties(consignor, consignee),
                new Service(serviceEntry.getCode(), addons),
                List.of(new GoodsItem(config.getDefaultPackageType(), List.of(
                        new Item(new ItemIdentification("0"), new GrossWeight(weightKg, "KGM"))
                ))),
                customsDeclaration(labelRequest, isoCode)
        );

        PostNordConfig.Application configApp = config.getApplication();
        Application application = (configApp != null && configApp.getApplicationId() != null)
                ? new Application(configApp.getApplicationId(), configApp.getName(), configApp.getVersion())
                : null;

        return new EdiInstruction(
                OffsetDateTime.now().toString(),
                "Instruction",
                labelRequest.orderId() + "_" + System.currentTimeMillis(),
                "Original", // "Original" = new booking; Change/Cancellation are seperate code paths, not a config switch
                application,
                config.isTestMode(), // set to true while testing - validates without creating a real booking
                List.of(shipment)
        );
    }

    /** CN22 för brev ut ur EU:s tullområde, null annars. */
    private CustomsDeclarationCn22 customsDeclaration(LabelRequest labelRequest, String isoCode) {
        CustomsDetails customs = labelRequest.customs();
        if (customs == null) {
            if (!"SE".equals(isoCode) && !SafetyDeclarationAppender.EU_COUNTRY_CODES.contains(isoCode)) {
                throw new IllegalArgumentException("Customs details are required for shipments to "
                        + labelRequest.countryName() + ". Is the userscript up to date (1.16 or later)?");
            }
            return null;
        }
        String eori = config.getSender().getEori();
        if (eori == null || eori.isBlank()) {
            throw new IllegalArgumentException("EORI-nummer saknas, det krävs på tulldeklarationen. Fyll i det i Cardmarket Shipping under Inställningar.");
        }
        GrossWeight weight = new GrossWeight(customs.weightGrams() / 1000.0, "KGM");
        Money value = new Money(customs.value(), customs.currency());

        String reference = customs.importerReference() == null ? "" : customs.importerReference().trim();
        String voec = null;
        String hmrc = null;
        List<Reference> references = null;
        if (!reference.isEmpty()) {
            switch (isoCode) {
                case "NO" -> voec = reference;
                case "GB" -> hmrc = reference;
                default -> references = List.of(new Reference(reference, "CU", "Importer VAT"));
            }
        }
        return new CustomsDeclarationCn22(
                "exportDeclaration", references, eori.trim(), voec, hmrc,
                customs.originCountry(), List.of(customs.hsCode()),
                new CategoryOfItem(List.of("SALE OF GOODS")),
                List.of(new CustomsRow(customs.description(), new Quantity(customs.quantity()), weight, value,
                        customs.hsCode(), customs.originCountry(), 1)),
                weight, value);
    }
}
