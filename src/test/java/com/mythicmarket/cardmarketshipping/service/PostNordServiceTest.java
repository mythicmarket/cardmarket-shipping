package com.mythicmarket.cardmarketshipping.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PostNordServiceTest {

    @Test
    void showsOnlyTheExplanationWhenThereIsOne() {
        assertEquals("Phone is missing", PostNordService.explanation(
                "{\"compositeFault\":{\"faults\":[{\"faultCode\":\"X\",\"explanationText\":\"Phone is missing\"}]}}"));
        assertEquals("<html>502</html>", PostNordService.explanation("<html>502</html>"));
    }
}
