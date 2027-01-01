package com.mythicmarket.cardmarketshipping.app;

import com.mythicmarket.cardmarketshipping.config.ElinSettings;
import com.mythicmarket.cardmarketshipping.config.LabelSettings;
import com.mythicmarket.cardmarketshipping.config.PostNordConfig;
import com.mythicmarket.cardmarketshipping.config.PrinterConfig;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Läser och sparar inställningarna. Ändringar gäller direkt, utan omstart. */
@Service
@RequiredArgsConstructor
public class SettingsService {

    private final PostNordConfig postNord;
    private final PrinterConfig printer;
    private final LabelSettings labels;
    private final ElinSettings elin;

    /**
     * @param apiKey    bara när användaren skriver in en ny; lämnas alltid tom på vägen ut
     * @param apiKeySet om en nyckel finns sparad
     */
    public record Settings(
            String senderName, String senderStreet, String senderZipCode, String senderCity, String senderEori,
            boolean printerEnabled, String printerName, int labelLengthMm, boolean safetyDeclaration,
            @Nullable String apiKey, boolean apiKeySet, String customerNumber, String issuerCode,
            String applicationId, boolean testMode, @Nullable String elinSsid, @Nullable String elinContactPerson) {
    }

    public Settings current() {
        PostNordConfig.Sender sender = postNord.getSender();
        Integer applicationId = postNord.getApplication().getApplicationId();
        return new Settings(
                text(sender.getName()), text(sender.getStreet()), text(sender.getZipCode()), text(sender.getCity()),
                text(sender.getEori()),
                printer.isEnabled(), text(printer.getName()), labels.getLengthMm(), labels.isSafetyDeclarationEnabled(),
                null, !text(postNord.getApiKey()).isEmpty(), text(postNord.getCustomerNumber()),
                text(postNord.getIssuerCode()), applicationId == null ? "" : applicationId.toString(),
                postNord.isTestMode(), text(elin.getSsid()), text(elin.getContactPerson()));
    }

    public synchronized void save(Settings settings) throws IOException {
        String applicationId = text(settings.applicationId());
        if (!applicationId.matches("\\d{0,9}")) {
            throw new IllegalArgumentException("Applikations-id ska bara innehålla siffror.");
        }
        if (settings.labelLengthMm() < 50 || settings.labelLengthMm() > 500) {
            throw new IllegalArgumentException("Etikettens längd ska vara mellan 50 och 500 mm.");
        }

        String elinSsid = text(settings.elinSsid());
        if (!elinSsid.matches("(\\d{6})?")) {
            throw new IllegalArgumentException("Inlämningsställets nummer ska ha sex siffror.");
        }

        Map<String, String> changes = new LinkedHashMap<>();
        changes.put("SENDER_NAME", text(settings.senderName()));
        changes.put("SENDER_STREET", text(settings.senderStreet()));
        changes.put("SENDER_ZIP_CODE", text(settings.senderZipCode()));
        changes.put("SENDER_CITY", text(settings.senderCity()));
        changes.put("SENDER_EORI", text(settings.senderEori()).replaceAll("\\s", "").toUpperCase());
        changes.put("PRINTER_ENABLED", Boolean.toString(settings.printerEnabled()));
        changes.put("PRINTER_NAME", text(settings.printerName()));
        changes.put("LABEL_LENGTH_MM", Integer.toString(settings.labelLengthMm()));
        changes.put("SAFETY_DECLARATION_ENABLED", Boolean.toString(settings.safetyDeclaration()));
        changes.put("POSTNORD_CUSTOMER_NUMBER", text(settings.customerNumber()));
        changes.put("POSTNORD_ISSUER_CODE", text(settings.issuerCode()));
        changes.put("POSTNORD_APPLICATION_ID", applicationId);
        changes.put("POSTNORD_TEST_MODE", Boolean.toString(settings.testMode()));
        changes.put("ELIN_SSID", elinSsid);
        changes.put("ELIN_CONTACT_PERSON", text(settings.elinContactPerson()));
        String apiKey = text(settings.apiKey());
        if (!apiKey.isEmpty()) {
            changes.put("POSTNORD_API_KEY", apiKey);
        }
        SettingsFile.update(AppPaths.settingsFile(), changes);

        PostNordConfig.Sender sender = postNord.getSender();
        sender.setName(changes.get("SENDER_NAME"));
        sender.setStreet(changes.get("SENDER_STREET"));
        sender.setZipCode(changes.get("SENDER_ZIP_CODE"));
        sender.setCity(changes.get("SENDER_CITY"));
        sender.setEori(changes.get("SENDER_EORI"));
        printer.setEnabled(settings.printerEnabled());
        printer.setName(changes.get("PRINTER_NAME"));
        labels.setLengthMm(settings.labelLengthMm());
        labels.setSafetyDeclarationEnabled(settings.safetyDeclaration());
        postNord.setCustomerNumber(changes.get("POSTNORD_CUSTOMER_NUMBER"));
        postNord.setIssuerCode(changes.get("POSTNORD_ISSUER_CODE"));
        postNord.getApplication().setApplicationId(applicationId.isEmpty() ? null : Integer.valueOf(applicationId));
        postNord.setTestMode(settings.testMode());
        elin.setSsid(elinSsid);
        elin.setContactPerson(changes.get("ELIN_CONTACT_PERSON"));
        if (!apiKey.isEmpty()) {
            postNord.setApiKey(apiKey);
        }
    }

    /** Det som måste fyllas i innan en etikett kan bokas, i klartext. Tom lista när allt finns. */
    public List<String> missing() {
        List<String> missing = new ArrayList<>();
        Settings settings = current();
        if (!settings.apiKeySet()) missing.add("PostNords API-nyckel");
        if (settings.customerNumber().isEmpty()) missing.add("kundnummer");
        if (settings.issuerCode().isEmpty()) missing.add("issuer code");
        if (settings.senderName().isEmpty()) missing.add("avsändarens namn");
        if (settings.senderStreet().isEmpty()) missing.add("avsändarens gata");
        if (settings.senderZipCode().isEmpty()) missing.add("avsändarens postnummer");
        if (settings.senderCity().isEmpty()) missing.add("avsändarens ort");
        return missing;
    }

    private static String text(@Nullable String value) {
        return value == null ? "" : value.strip();
    }
}
