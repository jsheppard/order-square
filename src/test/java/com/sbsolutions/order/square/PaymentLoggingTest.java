package com.sbsolutions.order.square;

import junit.framework.Test;
import junit.framework.TestCase;
import junit.framework.TestSuite;
import java.time.LocalDate;
import java.util.Map;

/**
 * Test to trigger payment API logging
 */
public class PaymentLoggingTest extends TestCase {

    public PaymentLoggingTest(String testName) {
        super(testName);
    }

    public static Test suite() {
        return new TestSuite(PaymentLoggingTest.class);
    }

    public void testLogPaymentStructure() throws Exception {
        LocalDate startDate = LocalDate.of(2026, 8, 31);
        LocalDate endDate = LocalDate.of(2026, 8, 31);

        System.out.println("\n\n======== DETAILED FEE AND SALES INVESTIGATION ========");
        System.out.println("Date range: " + startDate + " to " + endDate + "\n");

        try {
            // Load config and create client
            java.io.InputStream inputStream = SquareSales.class.getResourceAsStream("/config.properties");
            java.util.Properties prop = new java.util.Properties();
            prop.load(inputStream);
            String token = prop.getProperty("SQUARE_ACCESS_TOKEN");

            com.squareup.square.AsyncSquareClient client = com.squareup.square.AsyncSquareClient.builder()
                .token(token)
                .environment(com.squareup.square.core.Environment.PRODUCTION)
                .build();

            // Investigate all orders and their details
            System.out.println("===== ORDER DETAILS INVESTIGATION =====");
            investigateOrders(client, startDate, endDate);

            // Test new settlement fees extraction from Orders API
            System.out.println("\n===== CARD SERVICE FEES =====");
            Map<String, java.math.BigDecimal> settlementFees = SquareSales.getSettlementFeesByOrderId(startDate, endDate).get();
            System.out.println("Card service fees found: " + settlementFees.size() + " orders");
            if (!settlementFees.isEmpty()) {
                java.math.BigDecimal total = settlementFees.values().stream().reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
                System.out.println("Total card service fees: $" + total);
            }

            // Test processing fees
            System.out.println("\n===== PROCESSING FEES =====");
            Map<String, java.math.BigDecimal> processingFees = SquareSales.getProcessingFeesByOrderId(startDate, endDate).get();
            System.out.println("Processing fees found: " + processingFees.size() + " orders");
            if (!processingFees.isEmpty()) {
                java.math.BigDecimal total = processingFees.values().stream().reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
                System.out.println("Total processing fees: $" + total);
            }

            // Investigate fee discrepancy
            System.out.println("\n===== DISCREPANCY INVESTIGATION =====");
            System.out.println("Square reports: $455.10");
            System.out.println("We calculated: $470.55");
            System.out.println("Difference: $15.45");
            System.out.println("\nPossible sources of the difference:");
            System.out.println("1. Line Items - ALL Taxes = $500.59 - $45.49 = $455.10 (EXACT MATCH)");
            System.out.println("   This suggests processing fees are NOT deducted in net sales");
            System.out.println("2. Our calculation deducts processing fees ($16.40)");
            System.out.println("   Square's calculation may not include processing fees in net sales");
            System.out.println("3. The $45.49 in taxes already includes the card service fee");
            System.out.println("   So we should NOT deduct it separately");

            // Test net sales calculation
            System.out.println("\n===== NET SALES CALCULATION =====");
            Map<String, java.math.BigDecimal> netSales = SquareSales.getNetSalesByDate(startDate, endDate).get();
            System.out.println("Current calculation (Line Items - All Fees):");
            netSales.forEach((date, amount) -> {
                System.out.println("  " + date + ": $" + amount);
            });

            // Calculate alternative: Line Items - All Taxes (no processing fee deduction)
            System.out.println("\nAlternative calculation (Line Items - Taxes only, no processing fees):");
            System.out.println("  2026-08-31: $" + java.math.BigDecimal.valueOf(500.59).subtract(java.math.BigDecimal.valueOf(45.49)));

        } catch (Exception e) {
            System.err.println("Error: " + e.getMessage());
            e.printStackTrace();
            throw e;
        }
    }

    private void investigateOrders(com.squareup.square.AsyncSquareClient client, LocalDate startDate, LocalDate endDate) throws Exception {
        com.squareup.square.types.SearchOrdersRequest req = com.squareup.square.types.SearchOrdersRequest.builder()
            .locationIds(java.util.Arrays.asList("BYA681BC1BTJ8"))
            .limit(250)
            .build();

        var response = client.orders().search(req).get();

        if (response.getOrders().isPresent()) {
            // Track by date
            java.util.Map<String, java.util.Map<String, java.math.BigDecimal>> dateBreakdown = new java.util.HashMap<>();

            for (com.squareup.square.types.Order order : response.getOrders().get()) {
                // Check order date
                if (order.getCreatedAt().isPresent()) {
                    java.time.Instant instant = java.time.Instant.parse(order.getCreatedAt().get());
                    java.time.ZonedDateTime chicagoTime = instant.atZone(java.time.ZoneId.of("America/Chicago"));
                    java.time.LocalDate orderDate = chicagoTime.toLocalDate();
                    String dateKey = orderDate.toString();

                    // Initialize date if needed
                    dateBreakdown.putIfAbsent(dateKey, new java.util.HashMap<>());
                    java.util.Map<String, java.math.BigDecimal> dayTotals = dateBreakdown.get(dateKey);

                    // Accumulate totals per date
                    if (order.getTotalMoney().isPresent()) {
                        java.math.BigDecimal amount = com.sbsolutions.square.models.SquareDataConverter
                            .convertMoneyToDecimal(java.util.Optional.of(order.getTotalMoney().get()));
                        dayTotals.put("gross", dayTotals.getOrDefault("gross", java.math.BigDecimal.ZERO).add(amount));
                    }

                    if (order.getTotalTipMoney().isPresent()) {
                        java.math.BigDecimal tip = com.sbsolutions.square.models.SquareDataConverter
                            .convertMoneyToDecimal(java.util.Optional.of(order.getTotalTipMoney().get()));
                        dayTotals.put("tips", dayTotals.getOrDefault("tips", java.math.BigDecimal.ZERO).add(tip));
                    }

                    if (order.getTotalTaxMoney().isPresent()) {
                        java.math.BigDecimal tax = com.sbsolutions.square.models.SquareDataConverter
                            .convertMoneyToDecimal(java.util.Optional.of(order.getTotalTaxMoney().get()));
                        dayTotals.put("total_tax", dayTotals.getOrDefault("total_tax", java.math.BigDecimal.ZERO).add(tax));
                    }

                    if (order.getTotalDiscountMoney().isPresent()) {
                        java.math.BigDecimal discount = com.sbsolutions.square.models.SquareDataConverter
                            .convertMoneyToDecimal(java.util.Optional.of(order.getTotalDiscountMoney().get()));
                        dayTotals.put("discounts", dayTotals.getOrDefault("discounts", java.math.BigDecimal.ZERO).add(discount));
                    }

                    // Extract card service fee and sales tax
                    if (order.getTaxes().isPresent()) {
                        for (com.squareup.square.types.OrderLineItemTax tax : order.getTaxes().get()) {
                            if (tax.getName().isPresent() && tax.getAppliedMoney().isPresent()) {
                                java.math.BigDecimal taxAmount = com.sbsolutions.square.models.SquareDataConverter
                                    .convertMoneyToDecimal(java.util.Optional.of(tax.getAppliedMoney().get()));
                                if (tax.getName().get().toLowerCase().contains("card service")) {
                                    dayTotals.put("card_service_fee", dayTotals.getOrDefault("card_service_fee", java.math.BigDecimal.ZERO).add(taxAmount));
                                } else if (tax.getName().get().toLowerCase().contains("sales tax")) {
                                    dayTotals.put("sales_tax", dayTotals.getOrDefault("sales_tax", java.math.BigDecimal.ZERO).add(taxAmount));
                                }
                            }
                        }
                    }
                }
            }

            // Print 8/31 detailed breakdown
            System.out.println("\n===== DETAILED 8/31 ORDER BREAKDOWN =====");
            var augustOrders = response.getOrders().get().stream()
                .filter(o -> o.getCreatedAt().isPresent())
                .filter(o -> {
                    java.time.Instant instant = java.time.Instant.parse(o.getCreatedAt().get());
                    java.time.LocalDate date = instant.atZone(java.time.ZoneId.of("America/Chicago")).toLocalDate();
                    return date.toString().equals("2026-08-31");
                })
                .toList();

            java.math.BigDecimal totalByTotalMoney = java.math.BigDecimal.ZERO;
            java.math.BigDecimal totalByNetAmounts = java.math.BigDecimal.ZERO;
            java.math.BigDecimal totalLineItems = java.math.BigDecimal.ZERO;

            for (com.squareup.square.types.Order order : augustOrders) {
                // Get total_money
                if (order.getTotalMoney().isPresent()) {
                    java.math.BigDecimal tm = com.sbsolutions.square.models.SquareDataConverter
                        .convertMoneyToDecimal(java.util.Optional.of(order.getTotalMoney().get()));
                    totalByTotalMoney = totalByTotalMoney.add(tm);
                }

                // Get net_amounts.total_money if available
                if (order.getNetAmounts().isPresent()) {
                    com.squareup.square.types.OrderMoneyAmounts netAmounts = order.getNetAmounts().get();
                    if (netAmounts.getTotalMoney().isPresent()) {
                        java.math.BigDecimal na = com.sbsolutions.square.models.SquareDataConverter
                            .convertMoneyToDecimal(java.util.Optional.of(netAmounts.getTotalMoney().get()));
                        totalByNetAmounts = totalByNetAmounts.add(na);
                    }
                }

                // Calculate from line items
                if (order.getLineItems().isPresent()) {
                    for (com.squareup.square.types.OrderLineItem item : order.getLineItems().get()) {
                        if (item.getTotalMoney().isPresent()) {
                            java.math.BigDecimal li = com.sbsolutions.square.models.SquareDataConverter
                                .convertMoneyToDecimal(java.util.Optional.of(item.getTotalMoney().get()));
                            totalLineItems = totalLineItems.add(li);
                        }
                    }
                }
            }

            System.out.println("Orders from 8/31: " + augustOrders.size());
            System.out.println("Total using total_money field: $" + totalByTotalMoney);
            System.out.println("Total using net_amounts.total_money field: $" + totalByNetAmounts);
            System.out.println("Total from line_items: $" + totalLineItems);

            // Print summary by date
            System.out.println("\n===== SUMMARY BY DATE =====");
            dateBreakdown.keySet().stream().sorted().forEach(date -> {
                System.out.println("\n" + date + ":");
                java.util.Map<String, java.math.BigDecimal> dayTotals = dateBreakdown.get(date);
                java.math.BigDecimal gross = dayTotals.getOrDefault("gross", java.math.BigDecimal.ZERO);
                java.math.BigDecimal tips = dayTotals.getOrDefault("tips", java.math.BigDecimal.ZERO);
                java.math.BigDecimal cardFee = dayTotals.getOrDefault("card_service_fee", java.math.BigDecimal.ZERO);
                java.math.BigDecimal totalTax = dayTotals.getOrDefault("total_tax", java.math.BigDecimal.ZERO);

                System.out.println("  Gross (total_money): $" + gross);
                System.out.println("  Tips: $" + tips);
                System.out.println("  Total Tax (reported): $" + totalTax);
                System.out.println("    - Sales Tax: $" + dayTotals.getOrDefault("sales_tax", java.math.BigDecimal.ZERO));
                System.out.println("    - Card Service Fee: $" + cardFee);
                System.out.println("  Discounts: $" + dayTotals.getOrDefault("discounts", java.math.BigDecimal.ZERO));
                System.out.println("  Gross minus Tips: $" + gross.subtract(tips));
            });
        }
    }
}
