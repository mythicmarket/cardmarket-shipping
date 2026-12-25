package com.mythicmarket.cardmarketshipping.service;

import com.mythicmarket.cardmarketshipping.config.PostNordConfig;
import com.mythicmarket.cardmarketshipping.dto.LabelRequest;
import com.mythicmarket.cardmarketshipping.service.payload.EdiInstruction.PartyDetails;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class PostNordPayloadBuilderTest {

    private static final String STREET = "Musterstraße 1";

    @Test
    void extraRowGetsItsOwnRowInsteadOfBeingGluedToTheStreet() {
        PartyDetails party = consignee("505");
        assertEquals("505", party.nameIdentification().careOfName());
        assertEquals(List.of(STREET), party.address().streets());
    }

    @Test
    void careOfPrefixIsNotWrittenTwice() {
        // PostNord skriver själva "c/o " framför raden.
        assertEquals("Anna Andersson", consignee("c/o Anna Andersson").nameIdentification().careOfName());
        assertEquals("Anna Andersson", consignee("C/O: Anna Andersson").nameIdentification().careOfName());
    }

    @Test
    void noExtraRowMeansNoCareOf() {
        for (String extra : new String[]{null, "", "  ", "c/o"}) {
            PartyDetails party = consignee(extra);
            assertNull(party.nameIdentification().careOfName());
            assertEquals(List.of(STREET), party.address().streets());
        }
        // Fältet ska inte ens finnas med i anropet.
        assertFalse(JsonMapper.builder().build().writeValueAsString(consignee(null)).contains("careOfName"));
    }

    @Test
    void anExtraRowTooLongForTheLabelStaysAfterTheStreet() {
        String longRow = "c/o " + "x".repeat(PostNordPayloadBuilder.MAX_EXTRA_ROW_LENGTH + 1);
        PartyDetails party = consignee(longRow);
        assertNull(party.nameIdentification().careOfName());
        assertEquals(List.of(STREET, longRow), party.address().streets());

        String fits = "x".repeat(PostNordPayloadBuilder.MAX_EXTRA_ROW_LENGTH);
        assertEquals(fits, consignee(fits).nameIdentification().careOfName());
    }

    private static PartyDetails consignee(String extraRow) {
        PostNordConfig.Sender sender = new PostNordConfig.Sender();
        sender.setName("Avsändaren");
        sender.setStreet("Gatan 1");
        sender.setZipCode("11122");
        sender.setCity("Stockholm");
        sender.setCountryCode("SE");
        PostNordConfig config = new PostNordConfig();
        config.setIssuerCode("Z12");
        config.setCustomerNumber("1234567890");
        config.setDefaultPackageType("EN");
        config.setSender(sender);

        LabelRequest request = new LabelRequest("Test Testsson", null, null, STREET, extraRow,
                "20095", "Hamburg", "Germany", "1", 50, "Priority Letter", null);
        return new PostNordPayloadBuilder(config)
                .build(request, new PostNordConfig.ServiceEntry("UX", null))
                .shipment().getFirst().parties().consignee().party();
    }
}
