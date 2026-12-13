package com.mythicmarket.cardmarketshipping.dto;

/**
 * A booked label: the ZPL to print and the shipment's tracking number (item id),
 * or {@code null} when PostNord's answer held none.
 */
public record GeneratedLabel(byte[] zpl, String trackingNumber) {
}
