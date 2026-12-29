package com.mythicmarket.cardmarketshipping;

import com.mythicmarket.cardmarketshipping.config.LocalOnlyFilter;
import com.mythicmarket.cardmarketshipping.config.PostNordConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipInputStream;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Hela programmet utan inställningar, som första gången det startas på en ny dator. */
@SpringBootTest(properties = "app.update-check-enabled=false")
@AutoConfigureMockMvc
class CardmarketShippingApplicationTests {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PostNordConfig postNord;

    @Test
    void insuredLettersAndDhlOrdersBecomeRekPaidByInvoice() {
        // Utan FE (eller FR) nekar PostNord rek.
        PostNordConfig.ServiceEntry rek = new PostNordConfig.ServiceEntry("RR", "FE");
        assertEquals(rek, postNord.resolveService("Insured Letter (1:a-klassbrev Rek)"));
        assertEquals(rek, postNord.resolveService("DHL Package size S"));
        assertEquals("UX", postNord.resolveService("Priority Letter").getCode());
    }

    @Test
    void parcelsAbroadBecomeTrackedLetters() {
        assertEquals("34", postNord.resolveService("Tracked Letter").getCode());
        assertEquals(postNord.resolveService("Tracked Letter"), postNord.resolveService("Postpaket utrikes"));
    }

    @Test
    void startsWithoutSettingsAndSaysWhatIsMissing() throws Exception {
        mvc.perform(get("/api/app/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.missing", hasItem("PostNords API-nyckel")));
        mvc.perform(get("/")).andExpect(status().isOk()).andExpect(forwardedUrl("index.html"));
    }

    @Test
    void turnsAwayOtherHostNames() throws Exception {
        mvc.perform(get("http://evil.example:8081/api/app/status")).andExpect(status().isForbidden());
    }

    @Test
    void changesNeedTheAppsOwnHeader() throws Exception {
        mvc.perform(post("/api/app/update/install")).andExpect(status().isForbidden());
        mvc.perform(post("/api/app/update/install").header(LocalOnlyFilter.APP_HEADER, "1"))
                .andExpect(status().isOk());
    }

    @Test
    void otherSitesMayNotAskToSendTheHeader() throws Exception {
        mvc.perform(options("/api/app/update/install").header("Origin", "https://www.cardmarket.com")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", LocalOnlyFilter.APP_HEADER))
                .andExpect(status().isForbidden());
    }

    @Test
    void failedLabelsAreRememberedWithTheReason() throws Exception {
        String request = """
                {"buyerName":"Testa Testsson","street":"Gatan 1","postalCode":"11111","city":"Örebro",
                 "countryName":"Sweden","orderId":"42","weightGrams":50,"serviceType":"Priority Letter"}""";
        try {
            mvc.perform(post("/api/labels/generate").contentType(MediaType.APPLICATION_JSON).content(request));
        } catch (Exception expected) {
            // MockMvc skickar felet vidare istället för att göra ett svar av det.
        }
        mvc.perform(get("/api/app/status"))
                .andExpect(jsonPath("$.labels[0].recipient").value("Testa Testsson"))
                .andExpect(jsonPath("$.labels[0].outcome").value("FAILED"))
                .andExpect(jsonPath("$.labels[0].error", containsString("Inställningar")));
    }

    @Test
    void aScannedBatchIsHandedToScrollRackAndOnlyToScrollRack(@TempDir Path scanned) throws Exception {
        JsonMapper json = JsonMapper.builder().build();
        Files.writeString(scanned.resolve("Dokument_0002.jpg"), "andra");
        Files.writeString(scanned.resolve("Dokument_0001.jpg"), "forsta");
        mvc.perform(put("/api/app/scan/folder").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("folder", scanned.toString()))))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/app/scan/folder").header(LocalOnlyFilter.APP_HEADER, "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("folder", scanned.toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.first").value("Dokument_0001.jpg"));
        mvc.perform(get("/api/app/scan/image/1")).andExpect(status().isOk()).andExpect(content().string("andra"));

        mvc.perform(post("/api/app/scan/send").header(LocalOnlyFilter.APP_HEADER, "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"series\":\"QQ_3\",\"condition\":\"NM\",\"foil\":false,\"lang\":\"EN\"}"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.message", containsString("Serien")));
        MvcResult sent = mvc.perform(post("/api/app/scan/send").header(LocalOnlyFilter.APP_HEADER, "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"series\":\"QQ3\",\"condition\":\"EX\",\"foil\":false,\"lang\":\"EN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("QQ3_0002"))
                .andReturn();
        String token = sent.getResponse().getContentAsString().replaceAll("(?s).*t=([0-9a-f]{32}).*", "$1");
        assertEquals(32, token.length());

        mvc.perform(get("/api/scan/" + token).header("Origin", "https://kortscan.vercel.app"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://kortscan.vercel.app"))
                .andExpect(jsonPath("$.name").value("QQ3_0002"))
                .andExpect(jsonPath("$.condition").value("EX"))
                .andExpect(jsonPath("$.count").value(2));
        mvc.perform(get("/api/scan/" + token).header("Origin", "https://evil.example"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/scan/fel")).andExpect(status().isNotFound());

        byte[] zip = mvc.perform(get("/api/scan/" + token + "/zip").header("Origin", "https://kortscan.vercel.app"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            assertEquals("QQ3_0001.jpg", in.getNextEntry().getName());
            assertEquals("forsta", new String(in.readAllBytes()));
            assertEquals("QQ3_0002.jpg", in.getNextEntry().getName());
        }

        mvc.perform(post("/api/scan/" + token + "/done").header("Origin", "https://kortscan.vercel.app"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/scan/" + token)).andExpect(status().isNotFound());
        mvc.perform(get("/api/app/scan"))
                .andExpect(jsonPath("$.count").value(0))
                .andExpect(jsonPath("$.lastSent.name").value("QQ3_0002"));
        assertTrue(Files.exists(scanned.resolve("Skickade").resolve("QQ3_0002").resolve("QQ3_0002.jpg")));
    }
}
