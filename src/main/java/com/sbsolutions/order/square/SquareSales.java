package com.sbsolutions.order.square;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import com.squareup.square.AsyncSquareClient;
import com.squareup.square.core.Environment;
import com.squareup.square.types.Order;
import com.squareup.square.types.SearchOrdersRequest;
import com.squareup.square.types.SearchOrdersFilter;
import com.squareup.square.types.SearchOrdersSort;
import com.squareup.square.types.SearchOrdersDateTimeFilter;
import com.squareup.square.types.SearchOrdersQuery;
import com.squareup.square.types.SearchOrdersSortField;
import com.squareup.square.types.SortOrder;
import com.squareup.square.types.TimeRange;
import com.squareup.square.core.SquareApiException;
import com.squareup.square.types.Payment;
import com.squareup.square.types.ListPaymentsRequest;
import com.sbsolutions.square.models.SalesData;
import com.sbsolutions.square.models.LocationData;
import com.sbsolutions.square.models.OrderData;
import com.sbsolutions.square.models.SquareDataConverter;

public class SquareSales {
    public static java.util.concurrent.CompletableFuture<SalesData> getSales(
            LocalDate startDate, LocalDate endDate) {
        InputStream inputStream =
            SquareSales.class.getResourceAsStream("/config.properties");
        Properties prop = new Properties();

        try {
            prop.load(inputStream);
        } catch (IOException e) {
            return java.util.concurrent.CompletableFuture.failedFuture(
                new RuntimeException("Error reading properties file", e));
        }

        AsyncSquareClient client = AsyncSquareClient.builder()
            .token(prop.getProperty("SQUARE_ACCESS_TOKEN"))
            .environment(Environment.PRODUCTION)
            .build();

        return client.locations().list()
            .thenCompose(locationsResult -> {
                if (locationsResult.getLocations().isEmpty() ||
                    locationsResult.getLocations().get().isEmpty()) {
                    return java.util.concurrent.CompletableFuture.failedFuture(
                        new RuntimeException("No locations found"));
                }

                LocationData location = SquareDataConverter.convertLocation(
                    locationsResult.getLocations().get().get(0));
                return getSalesWithNetAmount(client, location, startDate, endDate);
            })
            .exceptionally(exception -> {
                handleException(exception);
                return null;
            });
    }

    public static java.util.concurrent.CompletableFuture<SalesData> getSales(
            AsyncSquareClient client, LocationData location, LocalDate startDate, LocalDate endDate) {
        return getSalesWithNetAmount(client, location, startDate, endDate);
    }

    public static java.util.concurrent.CompletableFuture<Map<String, BigDecimal>> getProcessingFeesByDate(
            LocalDate startDate, LocalDate endDate) {
        InputStream inputStream =
            SquareSales.class.getResourceAsStream("/config.properties");
        Properties prop = new Properties();

        try {
            prop.load(inputStream);
        } catch (IOException e) {
            return java.util.concurrent.CompletableFuture.failedFuture(
                new RuntimeException("Error reading properties file", e));
        }

        AsyncSquareClient client = AsyncSquareClient.builder()
            .token(prop.getProperty("SQUARE_ACCESS_TOKEN"))
            .environment(Environment.PRODUCTION)
            .build();

        return fetchProcessingFeesFromPayments(client, startDate, endDate)
            .exceptionally(exception -> {
                handleException(exception);
                return new HashMap<>();
            });
    }

    private static java.util.concurrent.CompletableFuture<SalesData> getSalesWithNetAmount(
            AsyncSquareClient client, LocationData location, LocalDate startDate, LocalDate endDate) {
        return fetchSalesData(client, location, startDate, endDate)
            .thenCompose(salesData -> {
                if (salesData == null) {
                    return java.util.concurrent.CompletableFuture.completedFuture(null);
                }
                return fetchProcessingFeesFromPayments(client, startDate, endDate)
                    .thenCompose(processingFeesMap ->
                        fetchSettlementFeesFromPayments(client, startDate, endDate)
                            .thenApply(settlementFeesMap -> {
                                BigDecimal totalProcessingFees = processingFeesMap.values().stream()
                                    .reduce(BigDecimal.ZERO, BigDecimal::add);
                                BigDecimal totalSettlementFees = settlementFeesMap.values().stream()
                                    .reduce(BigDecimal.ZERO, BigDecimal::add);
                                BigDecimal totalFees = totalProcessingFees.add(totalSettlementFees);
                                BigDecimal netAmount = salesData.getTotalAmount().subtract(totalFees);
                                return new SalesData(salesData.getStartDate(), salesData.getEndDate(),
                                    salesData.getLocation(), salesData.getOrders(), netAmount, salesData.getTotalOrderCount());
                            })
                    );
            })
            .exceptionally(exception -> {
                handleException(exception);
                return null;
            });
    }

    public static java.util.concurrent.CompletableFuture<Map<String, BigDecimal>> getProcessingFeesByOrderId(
            LocalDate startDate, LocalDate endDate) {
        InputStream inputStream =
            SquareSales.class.getResourceAsStream("/config.properties");
        Properties prop = new Properties();

        try {
            prop.load(inputStream);
        } catch (IOException e) {
            handleException(e);
            return java.util.concurrent.CompletableFuture.failedFuture(e);
        }

        return createAsyncClient(prop.getProperty("SQUARE_ACCESS_TOKEN"))
            .thenCompose(client -> fetchProcessingFeesFromPaymentsByOrderId(client, startDate, endDate));
    }

    private static java.util.concurrent.CompletableFuture<AsyncSquareClient> createAsyncClient(String token) {
        try {
            AsyncSquareClient client = AsyncSquareClient.builder()
                .token(token)
                .environment(Environment.PRODUCTION)
                .build();

            return java.util.concurrent.CompletableFuture.completedFuture(client);
        } catch (Exception e) {
            return java.util.concurrent.CompletableFuture.failedFuture(e);
        }
    }

    public static java.util.concurrent.CompletableFuture<Map<String, BigDecimal>> getNetSalesByDate(
            LocalDate startDate, LocalDate endDate) {
        return fetchSalesDataForGrossSales(startDate, endDate)
            .thenApply(salesData -> {
                Map<String, BigDecimal> netSalesByDate = new HashMap<>();
                if (salesData != null && salesData.getOrders() != null) {
                    for (com.sbsolutions.square.models.OrderData order : salesData.getOrders()) {
                        ZonedDateTime zdt = order.getCreatedAt();
                        if (zdt == null) continue;
                        String dateKey = zdt.withZoneSameInstant(ZoneId.of("America/Chicago")).toLocalDate().toString();

                        // Net Sales = Line Items - All Taxes
                        // Formula confirmed by investigation: Line Items ($500.59) - Taxes ($45.49) = $455.10
                        // Taxes include: Sales Tax + Card Service Fee (both in Square's taxes array)
                        // Processing fees are NOT deducted from net sales
                        BigDecimal lineItemsTotal = order.getLineItemsTotal();
                        if (lineItemsTotal == null || lineItemsTotal.compareTo(BigDecimal.ZERO) == 0) {
                            lineItemsTotal = order.getTotalAmount();
                        }

                        BigDecimal totalTaxes = order.getTotalTaxes();
                        if (totalTaxes == null) {
                            totalTaxes = BigDecimal.ZERO;
                        }

                        BigDecimal netAmount = lineItemsTotal.subtract(totalTaxes);
                        netSalesByDate.put(dateKey,
                            netSalesByDate.getOrDefault(dateKey, BigDecimal.ZERO).add(netAmount));
                    }
                }
                return netSalesByDate;
            })
            .exceptionally(exception -> {
                handleException(exception);
                return new HashMap<>();
            });
    }

    public static java.util.concurrent.CompletableFuture<Map<String, BigDecimal>> getSettlementFeesByOrderId(
            LocalDate startDate, LocalDate endDate) {
        InputStream inputStream =
            SquareSales.class.getResourceAsStream("/config.properties");
        Properties prop = new Properties();

        try {
            prop.load(inputStream);
        } catch (IOException e) {
            handleException(e);
            return java.util.concurrent.CompletableFuture.failedFuture(e);
        }

        return createAsyncClient(prop.getProperty("SQUARE_ACCESS_TOKEN"))
            .thenCompose(client -> fetchSettlementFeesFromOrdersApi(client, startDate, endDate));
    }

    private static java.util.concurrent.CompletableFuture<SalesData> fetchSalesDataForGrossSales(
            LocalDate startDate, LocalDate endDate) {
        InputStream inputStream =
            SquareSales.class.getResourceAsStream("/config.properties");
        Properties prop = new Properties();

        try {
            prop.load(inputStream);
        } catch (IOException e) {
            return java.util.concurrent.CompletableFuture.failedFuture(
                new RuntimeException("Error reading properties file", e));
        }

        AsyncSquareClient client = AsyncSquareClient.builder()
            .token(prop.getProperty("SQUARE_ACCESS_TOKEN"))
            .environment(Environment.PRODUCTION)
            .build();

        return client.locations().list()
            .thenCompose(locationsResult -> {
                if (locationsResult.getLocations().isEmpty() ||
                    locationsResult.getLocations().get().isEmpty()) {
                    return java.util.concurrent.CompletableFuture.failedFuture(
                        new RuntimeException("No locations found"));
                }

                LocationData location = SquareDataConverter.convertLocation(
                    locationsResult.getLocations().get().get(0));
                return fetchSalesData(client, location, startDate, endDate);
            })
            .exceptionally(exception -> {
                handleException(exception);
                return null;
            });
    }

    private static java.util.concurrent.CompletableFuture<Map<String, BigDecimal>> fetchProcessingFeesFromPaymentsByOrderId(
            AsyncSquareClient client, LocalDate startDate, LocalDate endDate) {
        ZonedDateTime startDateTime = LocalDateTime.of(startDate.getYear(), startDate.getMonth(),
            startDate.getDayOfMonth(), 0, 0, 0)
            .atZone(ZoneId.of("America/Chicago"));
        ZonedDateTime endDateTime = LocalDateTime.of(endDate.getYear(), endDate.getMonth(),
            endDate.getDayOfMonth(), 23, 59, 59)
            .atZone(ZoneId.of("America/Chicago"));

        ListPaymentsRequest request = ListPaymentsRequest.builder()
            .beginTime(startDateTime.format(DateTimeFormatter.ISO_INSTANT))
            .endTime(endDateTime.format(DateTimeFormatter.ISO_INSTANT))
            .limit(200)
            .build();

        return client.payments().list(request)
            .thenApply(result -> {
                Map<String, BigDecimal> feesMap = new HashMap<>();
                for (Payment payment : result) {
                    if (payment.getOrderId().isPresent()) {
                        String orderId = payment.getOrderId().get();
                        if (payment.getProcessingFee().isPresent()) {
                            java.util.List<com.squareup.square.types.ProcessingFee> processingFees =
                                payment.getProcessingFee().get();
                            BigDecimal totalFee = BigDecimal.ZERO;
                            for (com.squareup.square.types.ProcessingFee fee : processingFees) {
                                totalFee = totalFee.add(SquareDataConverter.convertMoneyToDecimal(
                                    fee.getAmountMoney()));
                            }
                            if (totalFee.compareTo(BigDecimal.ZERO) != 0) {
                                feesMap.put(orderId, totalFee);
                            }
                        }
                    }
                }
                return feesMap;
            })
            .exceptionally(e -> {
                System.err.println("ERROR fetching payments by orderId: " + e.getMessage());
                e.printStackTrace();
                return new HashMap<>();
            });
    }

    private static java.util.concurrent.CompletableFuture<Map<String, BigDecimal>> fetchSettlementFeesFromOrdersApi(
            AsyncSquareClient client, LocalDate startDate, LocalDate endDate) {
        return java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            Map<String, BigDecimal> feesByOrderId = new HashMap<>();
            try {
                // Search for orders in the date range
                ZonedDateTime startDateTime = LocalDateTime.of(startDate.getYear(), startDate.getMonth(),
                    startDate.getDayOfMonth(), 0, 0, 0)
                    .atZone(ZoneId.of("America/Chicago"));
                ZonedDateTime endDateTime = LocalDateTime.of(endDate.getYear(), endDate.getMonth(),
                    endDate.getDayOfMonth(), 23, 59, 59)
                    .atZone(ZoneId.of("America/Chicago"));

                com.squareup.square.types.SearchOrdersRequest request = com.squareup.square.types.SearchOrdersRequest.builder()
                    .locationIds(java.util.Arrays.asList("BYA681BC1BTJ8"))
                    .limit(250)
                    .build();

                var response = client.orders().search(request).get();

                if (response.getOrders().isPresent()) {
                    for (com.squareup.square.types.Order order : response.getOrders().get()) {
                        String orderId = order.getId().orElse("unknown");

                        // Check if order is in date range
                        if (order.getCreatedAt().isPresent()) {
                            ZonedDateTime chicagoTime;
                            try {
                                // Try parsing with ISO_INSTANT first
                                ZonedDateTime createdAt = ZonedDateTime.parse(order.getCreatedAt().get(), DateTimeFormatter.ISO_INSTANT);
                                chicagoTime = createdAt.withZoneSameInstant(ZoneId.of("America/Chicago"));
                            } catch (Exception e) {
                                // Fallback: parse as instant and convert
                                try {
                                    java.time.Instant instant = java.time.Instant.parse(order.getCreatedAt().get());
                                    chicagoTime = instant.atZone(ZoneId.of("America/Chicago"));
                                } catch (Exception e2) {
                                    continue;
                                }
                            }

                            if ((chicagoTime.isEqual(startDateTime) || chicagoTime.isAfter(startDateTime)) &&
                                (chicagoTime.isEqual(endDateTime) || chicagoTime.isBefore(endDateTime))) {

                                // Extract card service fees from taxes array
                                if (order.getTaxes().isPresent()) {
                                    BigDecimal totalCardServiceFee = BigDecimal.ZERO;
                                    for (com.squareup.square.types.OrderLineItemTax tax : order.getTaxes().get()) {
                                        // Look for taxes with name "card service fee"
                                        if (tax.getName().isPresent() &&
                                            tax.getName().get().toLowerCase().contains("card service")) {
                                            if (tax.getAppliedMoney().isPresent()) {
                                                BigDecimal taxAmount = SquareDataConverter.convertMoneyToDecimal(java.util.Optional.of(tax.getAppliedMoney().get()));
                                                totalCardServiceFee = totalCardServiceFee.add(taxAmount);
                                            }
                                        }
                                    }
                                    if (totalCardServiceFee.compareTo(BigDecimal.ZERO) > 0) {
                                        feesByOrderId.put(orderId, totalCardServiceFee);
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (Exception e) {
                // Log error if needed, but silently continue
            }
            return feesByOrderId;
        });
    }

    private static java.util.concurrent.CompletableFuture<Map<String, BigDecimal>> fetchProcessingFeesFromPayments(
            AsyncSquareClient client, LocalDate startDate, LocalDate endDate) {
        ZonedDateTime startDateTime = LocalDateTime.of(startDate.getYear(), startDate.getMonth(),
            startDate.getDayOfMonth(), 0, 0, 0)
            .atZone(ZoneId.of("America/Chicago"));
        ZonedDateTime endDateTime = LocalDateTime.of(endDate.getYear(), endDate.getMonth(),
            endDate.getDayOfMonth(), 23, 59, 59)
            .atZone(ZoneId.of("America/Chicago"));

        ListPaymentsRequest request = ListPaymentsRequest.builder()
            .beginTime(startDateTime.format(DateTimeFormatter.ISO_INSTANT))
            .endTime(endDateTime.format(DateTimeFormatter.ISO_INSTANT))
            .limit(200)
            .build();

        return client.payments().list(request)
            .thenApply(result -> {
                Map<String, BigDecimal> feesMap = new HashMap<>();
                for (Payment payment : result) {
                    if (payment.getProcessingFee().isPresent()) {
                        java.util.List<com.squareup.square.types.ProcessingFee> processingFees =
                            payment.getProcessingFee().get();
                        BigDecimal totalFee = BigDecimal.ZERO;
                        for (com.squareup.square.types.ProcessingFee fee : processingFees) {
                            totalFee = totalFee.add(SquareDataConverter.convertMoneyToDecimal(
                                fee.getAmountMoney()));
                        }
                        if (totalFee.compareTo(BigDecimal.ZERO) != 0) {
                            ZonedDateTime paymentDate = payment.getCreatedAt()
                                .map(createdAt -> {
                                    try {
                                        return ZonedDateTime.parse(createdAt, DateTimeFormatter.ISO_OFFSET_DATE_TIME);
                                    } catch (Exception e) {
                                        return ZonedDateTime.parse(createdAt, DateTimeFormatter.ISO_INSTANT);
                                    }
                                })
                                .orElse(null);

                            String dateKey = paymentDate != null
                                ? paymentDate.withZoneSameInstant(ZoneId.of("America/Chicago")).toLocalDate().toString()
                                : "unknown";
                            feesMap.put(dateKey,
                                feesMap.getOrDefault(dateKey, BigDecimal.ZERO).add(totalFee));
                        }
                    }
                }
                return feesMap;
            })
            .exceptionally(e -> {
                System.err.println("ERROR fetching payments: " + e.getMessage());
                e.printStackTrace();
                return new HashMap<>();
            });
    }

    private static java.util.concurrent.CompletableFuture<Map<String, BigDecimal>> fetchSettlementFeesFromPayments(
            AsyncSquareClient client, LocalDate startDate, LocalDate endDate) {
        ZonedDateTime startDateTime = LocalDateTime.of(startDate.getYear(), startDate.getMonth(),
            startDate.getDayOfMonth(), 0, 0, 0)
            .atZone(ZoneId.systemDefault());
        ZonedDateTime endDateTime = LocalDateTime.of(endDate.getYear(), endDate.getMonth(),
            endDate.getDayOfMonth(), 23, 59, 59)
            .atZone(ZoneId.systemDefault());

        ListPaymentsRequest request = ListPaymentsRequest.builder()
            .beginTime(startDateTime.format(DateTimeFormatter.ISO_INSTANT))
            .endTime(endDateTime.format(DateTimeFormatter.ISO_INSTANT))
            .limit(100)
            .build();

        return client.payments().list(request)
            .thenApply(result -> {
                Map<String, BigDecimal> feesMap = new HashMap<>();
                for (Payment payment : result) {
                    BigDecimal settlementFee = extractSettlementFee(payment);
                    if (settlementFee.compareTo(BigDecimal.ZERO) > 0) {
                        String dateKey = payment.getCreatedAt()
                            .map(createdAt -> createdAt.substring(0, 10))
                            .orElse("unknown");
                        feesMap.put(dateKey,
                            feesMap.getOrDefault(dateKey, BigDecimal.ZERO).add(settlementFee));
                    }
                }
                return feesMap;
            })
            .exceptionally(e -> {
                System.err.println("ERROR fetching settlement fees: " + e.getMessage());
                e.printStackTrace();
                return new HashMap<>();
            });
    }

    private static BigDecimal extractSettlementFee(Payment payment) {
        return BigDecimal.ZERO;
    }

    private static java.util.concurrent.CompletableFuture<SalesData> fetchSalesData(
            AsyncSquareClient client, LocationData location, LocalDate startDate, LocalDate endDate) {
        ZonedDateTime startDateTime = LocalDateTime.of(startDate.getYear(), startDate.getMonth(),
            startDate.getDayOfMonth(), 0, 0, 0)
            .atZone(ZoneId.systemDefault());
        ZonedDateTime endDateTime = LocalDateTime.of(endDate.getYear(), endDate.getMonth(),
            endDate.getDayOfMonth(), 23, 59, 59)
            .atZone(ZoneId.systemDefault());

        TimeRange timeRange = TimeRange.builder()
            .startAt(startDateTime.format(DateTimeFormatter.ISO_INSTANT))
            .endAt(endDateTime.format(DateTimeFormatter.ISO_INSTANT))
            .build();

        SearchOrdersDateTimeFilter dateTimeFilter = SearchOrdersDateTimeFilter.builder()
            .createdAt(timeRange)
            .build();

        SearchOrdersFilter filter = SearchOrdersFilter.builder()
            .dateTimeFilter(dateTimeFilter)
            .build();

        SearchOrdersSort sort = SearchOrdersSort.builder()
            .sortField(SearchOrdersSortField.CREATED_AT)
            .sortOrder(SortOrder.DESC)
            .build();

        SearchOrdersQuery query = SearchOrdersQuery.builder()
            .filter(filter)
            .sort(sort)
            .build();

        return fetchAllOrdersForSales(client, location, startDate, endDate, query, null);
    }

    public static void main(String[] args) {
        System.out.println("===== SQUARE SALES WITH PROCESSING FEES STARTED =====");
        System.out.flush();

        LocalDate endDate = LocalDate.now();
        LocalDate startDate = endDate.minusDays(30);

        getProcessingFeesByDate(startDate, endDate).thenAccept(feesMap -> {
            System.out.println("\n--- Processing Fees by Date ---");
            feesMap.forEach((date, fee) ->
                System.out.printf("Date: %s | Processing Fee: $%s%n", date, fee)
            );
        }).join();

        getNetSalesByDate(startDate, endDate).thenAccept(netSalesMap -> {
            System.out.println("\n--- Net Sales (Sales - Processing Fees) by Date ---");
            BigDecimal totalNetSales = BigDecimal.ZERO;
            for (Map.Entry<String, BigDecimal> entry : netSalesMap.entrySet()) {
                System.out.printf("Date: %s | Net Sales: $%s%n", entry.getKey(), entry.getValue());
                totalNetSales = totalNetSales.add(entry.getValue());
            }
            System.out.printf("Total Net Sales: $%s%n", totalNetSales);
        }).join();

        System.out.println("\n===== WEEKLY SALES LISTER STARTED =====");
        System.out.flush();
        InputStream inputStream =
            SquareSales.class.getResourceAsStream("/config.properties");
        Properties prop = new Properties();

        try {
            prop.load(inputStream);
        } catch (IOException e) {
            System.out.println("Error reading properties file");
            e.printStackTrace();
            return;
        }

        AsyncSquareClient client = AsyncSquareClient.builder()
            .token(prop.getProperty("SQUARE_ACCESS_TOKEN"))
            .environment(Environment.PRODUCTION)
            .build();

        client.locations().list()
            .thenAccept(locationsResult -> {
                locationsResult.getLocations().ifPresent(locations -> {
                    if (locations.isEmpty()) {
                        System.out.println("No locations found.");
                        return;
                    }

                    String mainLocationId = locations.get(0).getId().orElse(null);
                    String mainLocationName = locations.get(0).getName().orElse("Main Location");

                    if (mainLocationId == null) {
                        System.out.println("Main location has no ID.");
                        return;
                    }

                    LocationData location = SquareDataConverter.convertLocation(locations.get(0));

                    System.out.println("Fetching monthly sales for: " + mainLocationName);
                    LocalDate today = LocalDate.now();
                    LocalDate monthStart = LocalDate.of(today.getYear(), today.getMonth(), 1);
                    listSales(client, location, monthStart, today);
                });
            })
            .exceptionally(exception -> handleException(exception))
            .join();
    }

    private static void listSales(AsyncSquareClient client, LocationData location, LocalDate startDate, LocalDate endDate) {
        System.out.println("\nFetching sales data...");
        System.out.flush();

        ZonedDateTime startDateTime = LocalDateTime.of(startDate.getYear(), startDate.getMonth(),
            startDate.getDayOfMonth(), 0, 0, 0)
            .atZone(ZoneId.systemDefault());
        ZonedDateTime endDateTime = LocalDateTime.of(endDate.getYear(), endDate.getMonth(),
            endDate.getDayOfMonth(), 23, 59, 59)
            .atZone(ZoneId.systemDefault());

        System.out.println("Date range: " + startDate + " to " + endDate);
        System.out.println("Location ID: " + location.getLocationId());
        System.out.flush();

        TimeRange timeRange = TimeRange.builder()
            .startAt(startDateTime.format(DateTimeFormatter.ISO_INSTANT))
            .endAt(endDateTime.format(DateTimeFormatter.ISO_INSTANT))
            .build();

        SearchOrdersDateTimeFilter dateTimeFilter = SearchOrdersDateTimeFilter.builder()
            .createdAt(timeRange)
            .build();

        SearchOrdersFilter filter = SearchOrdersFilter.builder()
            .dateTimeFilter(dateTimeFilter)
            .build();

        SearchOrdersSort sort = SearchOrdersSort.builder()
            .sortField(SearchOrdersSortField.CREATED_AT)
            .sortOrder(SortOrder.DESC)
            .build();

        SearchOrdersQuery query = SearchOrdersQuery.builder()
            .filter(filter)
            .sort(sort)
            .build();

        fetchAllOrders(client, location, startDate, endDate, query, null)
            .exceptionally(exception -> handleException(exception))
            .join();
    }

    private static java.util.concurrent.CompletableFuture<Void> fetchAllOrders(
            AsyncSquareClient client, LocationData location, LocalDate startDate, LocalDate endDate,
            SearchOrdersQuery query, String cursor) {
        return fetchAllOrdersRecursive(client, location, startDate, endDate, query, cursor, new ArrayList<>(), BigDecimal.ZERO);
    }

    private static java.util.concurrent.CompletableFuture<SalesData> fetchAllOrdersForSales(
            AsyncSquareClient client, LocationData location, LocalDate startDate, LocalDate endDate,
            SearchOrdersQuery query, String cursor) {
        return fetchAllOrdersRecursiveForSales(client, location, startDate, endDate, query, cursor, new ArrayList<>(), BigDecimal.ZERO);
    }

    private static java.util.concurrent.CompletableFuture<Void> fetchAllOrdersRecursive(
            AsyncSquareClient client, LocationData location, LocalDate startDate, LocalDate endDate,
            SearchOrdersQuery query, String cursor, List<OrderData> accumulatedOrders, BigDecimal accumulatedAmount) {

        SearchOrdersRequest request = SearchOrdersRequest.builder()
            .locationIds(Arrays.asList(location.getLocationId()))
            .query(query)
            .cursor(cursor)
            .limit(500)
            .build();

        return client.orders().search(request)
            .thenCompose(result -> {
                System.out.println("Order search result received");
                System.out.flush();

                if (result.getOrders().isEmpty()) {
                    if (cursor == null) {
                        System.out.println("No sales found for the specified date range.");
                        System.out.flush();
                    }
                    if (accumulatedOrders.isEmpty()) {
                        return java.util.concurrent.CompletableFuture.completedFuture(null);
                    }
                    SalesData salesData = new SalesData(startDate, endDate, location, accumulatedOrders, accumulatedAmount, accumulatedOrders.size());
                    displaySalesData(salesData);
                    return java.util.concurrent.CompletableFuture.completedFuture(null);
                }

                java.util.List<Order> orders = result.getOrders().get();
                if (orders.isEmpty()) {
                    if (cursor == null) {
                        System.out.println("No sales found for the specified date range.");
                        System.out.flush();
                    }
                    if (accumulatedOrders.isEmpty()) {
                        return java.util.concurrent.CompletableFuture.completedFuture(null);
                    }
                    SalesData salesData = new SalesData(startDate, endDate, location, accumulatedOrders, accumulatedAmount, accumulatedOrders.size());
                    displaySalesData(salesData);
                    return java.util.concurrent.CompletableFuture.completedFuture(null);
                }

                System.out.println("Fetched " + orders.size() + " orders (page cursor: " + (cursor != null ? "yes" : "initial") + ")");
                System.out.flush();

                List<OrderData> newOrderDataList = new ArrayList<>();
                BigDecimal newAmount = accumulatedAmount;

                for (Order order : orders) {
                    OrderData orderData = SquareDataConverter.convertOrder(order);
                    newOrderDataList.add(orderData);
                    newAmount = newAmount.add(orderData.getTotalAmount());
                }

                accumulatedOrders.addAll(newOrderDataList);

                String nextCursor = result.getCursor().orElse(null);
                if (nextCursor != null) {
                    System.out.println("Total orders so far: " + accumulatedOrders.size());
                    System.out.flush();
                    return fetchAllOrdersRecursive(client, location, startDate, endDate, query, nextCursor, accumulatedOrders, newAmount);
                } else {
                    System.out.println("All pages fetched. Total orders: " + accumulatedOrders.size());
                    System.out.flush();
                    SalesData salesData = new SalesData(startDate, endDate, location, accumulatedOrders, newAmount, accumulatedOrders.size());
                    displaySalesData(salesData);
                    return java.util.concurrent.CompletableFuture.completedFuture(null);
                }
            });
    }

    private static java.util.concurrent.CompletableFuture<SalesData> fetchAllOrdersRecursiveForSales(
            AsyncSquareClient client, LocationData location, LocalDate startDate, LocalDate endDate,
            SearchOrdersQuery query, String cursor, List<OrderData> accumulatedOrders, BigDecimal accumulatedAmount) {

        SearchOrdersRequest request = SearchOrdersRequest.builder()
            .locationIds(Arrays.asList(location.getLocationId()))
            .query(query)
            .cursor(cursor)
            .limit(500)
            .build();

        return client.orders().search(request)
            .thenCompose(result -> {
                if (result.getOrders().isEmpty()) {
                    if (accumulatedOrders.isEmpty()) {
                        return java.util.concurrent.CompletableFuture.completedFuture(null);
                    }
                    SalesData salesData = new SalesData(startDate, endDate, location, accumulatedOrders, accumulatedAmount, accumulatedOrders.size());
                    return java.util.concurrent.CompletableFuture.completedFuture(salesData);
                }

                java.util.List<Order> orders = result.getOrders().get();
                if (orders.isEmpty()) {
                    if (accumulatedOrders.isEmpty()) {
                        return java.util.concurrent.CompletableFuture.completedFuture(null);
                    }
                    SalesData salesData = new SalesData(startDate, endDate, location, accumulatedOrders, accumulatedAmount, accumulatedOrders.size());
                    return java.util.concurrent.CompletableFuture.completedFuture(salesData);
                }

                List<OrderData> newOrderDataList = new ArrayList<>();
                BigDecimal newAmount = accumulatedAmount;

                for (Order order : orders) {
                    OrderData orderData = SquareDataConverter.convertOrder(order);
                    newOrderDataList.add(orderData);
                    newAmount = newAmount.add(orderData.getTotalAmount());
                }

                accumulatedOrders.addAll(newOrderDataList);

                String nextCursor = result.getCursor().orElse(null);
                if (nextCursor != null) {
                    return fetchAllOrdersRecursiveForSales(client, location, startDate, endDate, query, nextCursor, accumulatedOrders, newAmount);
                } else {
                    SalesData salesData = new SalesData(startDate, endDate, location, accumulatedOrders, newAmount, accumulatedOrders.size());
                    return java.util.concurrent.CompletableFuture.completedFuture(salesData);
                }
            });
    }

    private static void displaySalesData(SalesData salesData) {
        System.out.println("Sales Summary:");
        System.out.println("====================");

        for (OrderData order : salesData.getOrders()) {
            System.out.printf("Order: %s | Date: %s | Amount: $%s | State: %s%n",
                order.getOrderId(), order.getCreatedAt(), order.getTotalAmount(), order.getState());

            if (order.getCustomer() != null) {
                System.out.printf("  Customer ID: %s%n", order.getCustomer().getCustomerId());
            }

            if (!order.getLineItems().isEmpty()) {
                System.out.println("  Line Items:");
                for (var item : order.getLineItems()) {
                    System.out.printf("    - %s (Qty: %s) - $%s%n",
                        item.getName(), item.getQuantity(), item.getTotalAmount());
                }
            }

            if (!order.getDiscounts().isEmpty()) {
                System.out.println("  Discounts:");
                for (var discount : order.getDiscounts()) {
                    System.out.printf("    - %s: -$%s%n", discount.getName(), discount.getAmount());
                }
            }

            if (!order.getTaxes().isEmpty()) {
                System.out.println("  Taxes:");
                for (var tax : order.getTaxes()) {
                    System.out.printf("    - %s: $%s%n", tax.getName(), tax.getAmount());
                }
            }

            System.out.println();
        }

        System.out.println("====================");
        System.out.printf("Total Orders: %d%n", salesData.getTotalOrderCount());
        System.out.printf("Total Sales: $%s%n", salesData.getTotalAmount());
    }

    private static Void handleException(Throwable exception) {
        if (exception.getCause() instanceof SquareApiException) {
            SquareApiException apiException = (SquareApiException) exception.getCause();
            apiException.errors().forEach(error -> {
                System.out.println("Error - Category: " + error.getCategory() +
                    ", Code: " + error.getCode() + ", Detail: " + error.getDetail());
            });
        } else {
            System.out.println("An unexpected error occurred:");
            exception.printStackTrace();
        }
        return null;
    }
}
