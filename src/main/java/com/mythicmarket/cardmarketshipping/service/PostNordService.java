package com.mythicmarket.cardmarketshipping.service;

import com.mythicmarket.cardmarketshipping.config.PostNordConfig;
import com.mythicmarket.cardmarketshipping.config.PostNordConfig.ServiceEntry;
import com.mythicmarket.cardmarketshipping.dto.GeneratedLabel;
import com.mythicmarket.cardmarketshipping.dto.LabelRequest;
import com.mythicmarket.cardmarketshipping.dto.PostNordLabelResponse;
import com.mythicmarket.cardmarketshipping.service.payload.EdiInstruction;
import com.mythicmarket.cardmarketshipping.util.CountryUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

@Service
@RequiredArgsConstructor
@Slf4j
public class PostNordService {

    private final PostNordConfig config;
    private final PostNordPayloadBuilder postNordPayloadBuilder;
    private final RestClient restClient;
    private final SafetyDeclarationAppender safetyDeclarationAppender;
    private final CustomsFormMerger customsFormMerger;

    public GeneratedLabel generateLabel(LabelRequest labelRequest) {
        log.info("Generating label for orderId={}, serviceType={}", labelRequest.orderId(), labelRequest.serviceType());

        ServiceEntry entry = config.resolveService(labelRequest.serviceType());
        if (entry == null) {
            log.warn("Unknown service type '{}' for orderId={} — check application.yaml serviceCodes map",
                    labelRequest.serviceType(), labelRequest.orderId());
            throw new IllegalArgumentException(
                    "Unknown service type: " + labelRequest.serviceType() +
                            ". Check application.yaml serviceCodes map.");
        }

        EdiInstruction payload = postNordPayloadBuilder.build(labelRequest, entry);

        String url = config.getUrl() + config.getApiKey() + config.getUrlParams();

        PostNordLabelResponse response;
        try {
            response = restClient.post()
                    .uri(url)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(PostNordLabelResponse.class);
        } catch (RestClientResponseException e) {
            // Bara svaret, aldrig e.getMessage(): där står adressen med API-nyckeln.
            log.error("PostNord rejected orderId={}: {} {}",
                    labelRequest.orderId(), e.getStatusCode(), e.getResponseBodyAsString());
            throw new IllegalStateException("PostNord said no: " + e.getResponseBodyAsString(), e);
        } catch (RestClientException e) {
            log.error("PostNord API call failed for orderId={}: {}", labelRequest.orderId(), e.getMessage());
            throw new IllegalStateException("PostNord API call failed - see logs for details.", e);
        }

        String labelData = extractBase64Label(response);
        String trackingNumber = TrackingNumberExtractor.extract(response, labelData);
        log.info("Label generated successfully for orderId={}, serviceType={}, trackingNumber={}",
                labelRequest.orderId(), labelRequest.serviceType(), trackingNumber);
        String zpl = labelRequest.customs() != null
                ? customsFormMerger.merge(labelData, labelRequest.customs(), LocalDate.now())
                : safetyDeclarationAppender.append(
                        labelData, CountryUtil.toIsoCode(labelRequest.countryName()), LocalDate.now());
        return new GeneratedLabel(zpl.getBytes(StandardCharsets.UTF_8), trackingNumber);
    }

    private String extractBase64Label(PostNordLabelResponse postnordLabelResponse) {
        if (postnordLabelResponse == null || postnordLabelResponse.labelPrintout()
                == null || postnordLabelResponse.labelPrintout().isEmpty()) {
            log.error("Postnord did not return a label. Response body: {}", postnordLabelResponse);
            throw new IllegalArgumentException("Postnord booking failed - see logs for details.");
        }
        return postnordLabelResponse.labelPrintout().getFirst().printout().data();
    }

}
