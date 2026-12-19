package com.mythicmarket.cardmarketshipping;

import com.mythicmarket.cardmarketshipping.config.LocalOnlyFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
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
}
