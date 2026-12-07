# Processing Fees Deduction Guide

## Overview

This implementation adds the ability to fetch Square payment processing fees and calculate net sales (gross sales minus processing fees) using the Square Payment/Settlement API.

## New Methods

### 1. `getProcessingFeesByDate(LocalDate startDate, LocalDate endDate)`

Fetches processing fees from the Square Payments API and groups them by date.

**Returns:** `CompletableFuture<Map<String, BigDecimal>>`
- Key: Date in ISO 8601 format (YYYY-MM-DD)
- Value: Total processing fees for that date

**Example:**
```java
LocalDate startDate = LocalDate.of(2026, 9, 1);
LocalDate endDate = LocalDate.of(2026, 9, 30);

SquareSales.getProcessingFeesByDate(startDate, endDate)
    .thenAccept(feesMap -> {
        feesMap.forEach((date, fee) ->
            System.out.printf("Date: %s | Processing Fee: $%s%n", date, fee)
        );
    })
    .join();
```

### 2. `getNetSalesByDate(LocalDate startDate, LocalDate endDate)`

Calculates net sales by combining gross sales with processing fees, deducting fees from sales on a per-date basis.

**Returns:** `CompletableFuture<Map<String, BigDecimal>>`
- Key: Date in ISO 8601 format (YYYY-MM-DD)
- Value: Net sales (total order amount - processing fees) for that date

**Example:**
```java
LocalDate startDate = LocalDate.of(2026, 9, 1);
LocalDate endDate = LocalDate.of(2026, 9, 30);

SquareSales.getNetSalesByDate(startDate, endDate)
    .thenAccept(netSalesMap -> {
        BigDecimal totalNetSales = BigDecimal.ZERO;
        for (Map.Entry<String, BigDecimal> entry : netSalesMap.entrySet()) {
            System.out.printf("Date: %s | Net Sales: $%s%n", 
                entry.getKey(), entry.getValue());
            totalNetSales = totalNetSales.add(entry.getValue());
        }
        System.out.printf("Total Net Sales: $%s%n", totalNetSales);
    })
    .join();
```

## How It Works

### Processing Fee Calculation

1. **Fetches Payments**: The implementation uses Square's Payments API to list all payments within a date range
2. **Extracts Processing Fees**: For each payment, it extracts the `processingFee` field which contains a list of `ProcessingFee` objects
3. **Aggregates by Date**: Each fee's `amountMoney` is converted to BigDecimal and summed up by date

### Net Sales Calculation

1. **Combines Data**: Uses `thenCombine` to fetch both sales data and processing fees concurrently
2. **Matches Orders to Fees**: For each order, matches it to the processing fees for that date
3. **Calculates Net Amount**: `Net Amount = Order Total - Processing Fees for that Date`
4. **Aggregates by Date**: Sums all net amounts for each date

## Data Flow

```
Square Payments API
    ↓
ListPaymentsRequest (with date range)
    ↓
SyncPagingIterable<Payment>
    ↓
Extract processingFee from each Payment
    ↓
Group by Date (YYYY-MM-DD)
    ↓
Map<String, BigDecimal> (date → total fees)
```

## Integration with Existing Code

The implementation integrates seamlessly with the existing `SquareSales` class:

- **Existing `getSales()` method**: Continues to work as before
- **New `getProcessingFeesByDate()` method**: Independently fetches fee data
- **New `getNetSalesByDate()` method**: Combines the two sources

## API References

### Payment Object Fields Used
- `payment.getId()`: Unique payment identifier
- `payment.getCreatedAt()`: Timestamp of the payment
- `payment.getAmountMoney()`: Total payment amount
- `payment.getProcessingFee()`: List of processing fees for the payment

### ProcessingFee Object Fields Used
- `fee.getAmountMoney()`: Individual fee amount (can be negative for refunds)
- `fee.getType()`: Fee type (INITIAL or ADJUSTMENT)
- `fee.getEffectiveAt()`: When the fee took effect

## Usage Examples

### Example 1: Monthly Processing Fee Report

```java
LocalDate today = LocalDate.now();
LocalDate monthStart = LocalDate.of(today.getYear(), today.getMonth(), 1);

SquareSales.getProcessingFeesByDate(monthStart, today)
    .thenAccept(feesMap -> {
        System.out.println("Monthly Processing Fees Report");
        System.out.println("================================");
        
        BigDecimal totalFees = BigDecimal.ZERO;
        for (Map.Entry<String, BigDecimal> entry : feesMap.entrySet()) {
            System.out.printf("%s: $%s%n", entry.getKey(), entry.getValue());
            totalFees = totalFees.add(entry.getValue());
        }
        
        System.out.printf("Total Fees: $%s%n", totalFees);
    })
    .join();
```

### Example 2: Net Revenue Report

```java
LocalDate startDate = LocalDate.of(2026, 9, 1);
LocalDate endDate = LocalDate.of(2026, 9, 30);

SquareSales.getNetSalesByDate(startDate, endDate)
    .thenAccept(netSalesMap -> {
        System.out.println("Net Revenue Report (Sept 1-30)");
        System.out.println("================================");
        
        BigDecimal totalGross = BigDecimal.ZERO;
        BigDecimal totalFees = BigDecimal.ZERO;
        
        SquareSales.getSales(startDate, endDate)
            .thenAccept(salesData -> {
                for (OrderData order : salesData.getOrders()) {
                    totalGross = totalGross.add(order.getTotalAmount());
                }
            })
            .join();
        
        for (BigDecimal netSales : netSalesMap.values()) {
            totalFees = totalFees.add(totalGross.subtract(netSales));
            totalGross = totalGross.add(netSales);
        }
        
        System.out.printf("Gross Sales: $%s%n", totalGross);
        System.out.printf("Processing Fees: $%s%n", totalFees);
        System.out.printf("Net Revenue: $%s%n", totalGross.subtract(totalFees));
    })
    .join();
```

## Configuration

The implementation requires a valid Square Access Token configured in `src/main/resources/config.properties`:

```properties
SQUARE_ACCESS_TOKEN=your_production_token_here
```

## Error Handling

Both methods include exception handling that logs errors and returns empty maps:

```java
.exceptionally(exception -> {
    handleException(exception);
    return new HashMap<>();  // or new Map<String, BigDecimal>
});
```

Check the console output for detailed error messages including:
- API error categories and codes
- Error details from Square
- Stack traces for unexpected errors

## Performance Considerations

- **Pagination**: The Payments API automatically handles pagination through `SyncPagingIterable`
- **Concurrent Execution**: `getNetSalesByDate()` fetches sales and fees in parallel using `thenCombine`
- **Date Range Filtering**: Always specify date ranges to limit API calls and improve performance

## Limitations

- Processing fees are fetched in 100-payment batches (default API limit)
- Dates are stored as ISO 8601 strings (YYYY-MM-DD) for date grouping
- Fee amounts can be negative (representing refunds or adjustments)

## Future Enhancements

Possible improvements:
- Add filtering by payment status (COMPLETED, PENDING, FAILED)
- Support for specific locations
- Add settlement deposits reporting
- Cache results for frequently accessed date ranges
