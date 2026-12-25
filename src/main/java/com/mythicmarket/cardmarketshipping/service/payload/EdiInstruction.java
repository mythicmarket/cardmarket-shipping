package com.mythicmarket.cardmarketshipping.service.payload;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public record EdiInstruction(
        String messageDate,
        String messageFunction,
        String messageId,
        String updateIndicator,
        Application application,
        boolean testIndicator,
        List<Shipment> shipment
) {

    public record Application(Integer applicationId, String name, String version) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Shipment(
            Parties parties,
            Service service,
            List<GoodsItem> goodsItem,
            CustomsDeclarationCn22 customsDeclarationCN22
    ) {
    }

    public record Parties(Consignor consignor, Consignee consignee) {
    }

    public record Consignor(
            String issuerCode,
            PartyIdentification partyIdentification,
            PartyDetails party
    ) {
    }

    public record Consignee(PartyDetails party) {
    }

    public record PartyIdentification(String partyId, String partyIdType) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PartyDetails(NameIdentification nameIdentification, Contact contact, Address address) {
    }

    /** {@code careOfName} skrivs ut som en egen rad, "c/o …", mellan namnet och gatan. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record NameIdentification(String name, String careOfName) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Contact(String contactName, String emailAddress, String phoneNo, String smsNo) {
    }

    public record Address(
            List<String> streets,
            String city,
            String postalCode,
            String countryCode
    ) {
    }

    public record Service(String basicServiceCode, List<String> additionalServiceCode) {
    }

    public record GoodsItem(String packageTypeCode, List<Item> items) {
    }

    public record ItemIdentification(String itemId) {
    }

    public record GrossWeight(double value, String unit) {
    }

    public record Item(ItemIdentification itemIdentification, GrossWeight grossWeight) {
    }

    /** {@code voec} gäller Norge och {@code hmrc} Storbritannien; PostNord kontrollerar formatet. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CustomsDeclarationCn22(
            String declarationType,
            List<Reference> references,
            @JsonProperty("EORIorPersonalIdNumber") String eori,
            String voec,
            String hmrc,
            String countryOfOrigin,
            List<String> hsTariffNumber,
            CategoryOfItem categoryOfItem,
            List<CustomsRow> detailedDescription,
            GrossWeight totalGrossWeight,
            Money totalValue
    ) {
    }

    public record Reference(String referenceNo, String referenceType, String referenceDesc) {
    }

    public record CategoryOfItem(List<String> categoryType) {
    }

    public record CustomsRow(
            String content,
            Quantity quantity,
            GrossWeight grossWeight,
            Money value,
            String hsTariffNumber,
            String countryCode,
            int rowNo
    ) {
    }

    public record Quantity(int value) {
    }

    public record Money(double amount, String currency) {
    }
}
