# Processing Fees Deduction Implementation Summary

## Overview

Implemented functionality to deduct processing fees from sales using Square's Payment/Settlement API. This allows you to calculate net revenue by subtracting processing fees from gross sales.

## Changes Made

### 1. **SquareSales.java** (Main Implementation)

**New Imports:**
- `com.squareup.square.types.Payment` - Payment data type
- `com.squareup.square.types.ListPaymentsRequest` - Request builder for payments API
- `java.time.format.DateTimeFormatter` - Date formatting utilities

**New Methods:**

#### `getProcessingFeesByDate(LocalDate startDate, LocalDate endDate)`
- Fetches payment processing fees from Square's Payments API
- Filters by date range
- Returns a `CompletableFuture<Map<String, BigDecimal>>` where:
  - Key: Date (YYYY-MM-DD format)
  - Value: Total processing fees for that date
- Async operation for non-blocking execution

#### `getNetSalesByDate(LocalDate startDate, LocalDate endDate)`
- Combines gross sales and processing fees
- Returns net sales (gross - fees) grouped by date
- Uses `thenCombine()` for concurrent fetching of both datasets
- Deducts processing fees from each order's amount

#### `fetchProcessingFeesFromPayments(AsyncSquareClient, LocalDate, LocalDate)`
- Private method that handles the actual payment API calls
- Builds a `ListPaymentsRequest` with date range filters
- Iterates through paginated payment results via `SyncPagingIterable`
- Extracts `processingFee` from each payment
- Aggregates fees by date

**Updated Methods:**

#### `main(String[] args)`
- Enhanced to demonstrate the new processing fee functionality
- Shows:
  - Fetching and displaying processing fees by date
  - Calculating and displaying net sales by date
  - Total net sales calculation across the date range
- Uses last 30 days as example period

### 2. **SquareDataConverter.java** (Data Model Conversion)

**New Imports:**
- `com.squareup.square.types.Payment` - For payment conversion

**New Methods:**

#### `convertPayment(Payment payment)`
- Converts Square Payment API response to `PaymentData` model
- Extracts all processing fees from the payment's fee list
- Properly handles `ProcessingFee` objects which contain `amountMoney` fields
- Returns complete `PaymentData` with all relevant fields

**Modified Methods:**

#### `convertMoneyToDecimal(Optional<Money>)`
- Changed from `private` to `public`
- Allows external code to convert Square Money objects to BigDecimal
- Used by payment processing fee extraction

### 3. **PaymentData.java** (Data Model - No Changes)

Already had support for processing fees:
- `processingFee: BigDecimal` field
- `getProcessingFee()` accessor method

## Technical Details

### Payment API Integration

```java
ListPaymentsRequest request = ListPaymentsRequest.builder()
    .beginTime(startDateTime.format(DateTimeFormatter.ISO_INSTANT))
    .endTime(endDateTime.format(DateTimeFormatter.ISO_INSTANT))
    .limit(100)
    .build();

client.payments().list(request)
    .thenApply(result -> /* process payments */)
```

**Key Points:**
- Uses `AsyncSquareClient` for non-blocking async operations
- Automatically handles pagination via `SyncPagingIterable<Payment>`
- Each payment can have multiple processing fees (e.g., for different types)

### Processing Fee Extraction

```java
if (payment.getProcessingFee().isPresent()) {
    List<ProcessingFee> processingFees = payment.getProcessingFee().get();
    for (ProcessingFee fee : processingFees) {
        totalFee = totalFee.add(convertMoneyToDecimal(fee.getAmountMoney()));
    }
}
```

**Key Points:**
- Processing fees are returned as a list (can have multiple fees per payment)
- Each fee has an amount in Square's Money format (cents)
- Amounts are converted to BigDecimal with automatic division by 100
- Fees can be positive (charges) or negative (adjustments/refunds)

### Date Grouping

- Orders and fees are grouped by ISO 8601 date format: `YYYY-MM-DD`
- Enables easy date-based reporting and analysis
- Handles dates in timezone-aware manner

## Testing

The implementation compiles successfully:
```
mvn clean package -DskipTests
```

Build results:
- ✅ order-square-models: Successfully installed
- ✅ order-square: Successfully compiled and packaged
- ✅ Both JAR and JAR-with-dependencies created

## Usage Example

```java
LocalDate start = LocalDate.of(2026, 9, 1);
LocalDate end = LocalDate.of(2026, 9, 30);

// Get processing fees
SquareSales.getProcessingFeesByDate(start, end)
    .thenAccept(feesMap -> {
        feesMap.forEach((date, fee) ->
            System.out.printf("Date: %s | Fee: $%s%n", date, fee)
        );
    })
    .join();

// Get net sales (sales minus fees)
SquareSales.getNetSalesByDate(start, end)
    .thenAccept(netSalesMap -> {
        netSalesMap.forEach((date, netSales) ->
            System.out.printf("Date: %s | Net Sales: $%s%n", date, netSales)
        );
    })
    .join();
```

## Files Modified

1. `/src/main/java/com/sbsolutions/order/square/SquareSales.java`
   - Added processing fee fetching logic
   - Added net sales calculation
   - Updated main() for demonstration

2. `../order-square-models/src/main/java/com/sbsolutions/square/models/SquareDataConverter.java`
   - Added payment conversion method
   - Made convertMoneyToDecimal() public

3. `/PROCESSING_FEES_GUIDE.md` (New)
   - Comprehensive usage documentation
   - Examples and best practices

4. `/IMPLEMENTATION_SUMMARY.md` (New)
   - This summary document

## Architecture

```
Square Payments API
        ↓
ListPaymentsRequest (async)
        ↓
SyncPagingIterable<Payment>
        ↓
Extract & Aggregate Processing Fees
        ↓
Map<Date, Total Fees>
        ↓
Combine with Sales Data
        ↓
Calculate Net Sales
        ↓
Map<Date, Net Sales>
```

## API Contracts

**Input:**
- `startDate: LocalDate` - Start of date range (inclusive)
- `endDate: LocalDate` - End of date range (inclusive)

**Output:**
- `Map<String, BigDecimal>` - Date → Amount mapping
  - Dates are ISO 8601 format strings (YYYY-MM-DD)
  - Amounts are BigDecimal with 2 decimal places

**Exceptions:**
- Returns empty Map on error
- Logs error details via `handleException()`

## Performance Characteristics

- **Time Complexity**: O(n) where n = number of payments in date range
- **Space Complexity**: O(m) where m = number of unique dates
- **API Calls**: Automatic pagination handled by SDK (1 call per 100 payments)
- **Execution**: Fully async/non-blocking

## Dependencies

No new Maven dependencies added. Uses existing:
- `com.squareup:square` (v47.1.0.20260819)
- `com.sbsolutions.square.models:order-square-models` (v1.0-SNAPSHOT)

## Next Steps

1. Configure your Square access token in `config.properties`
2. Run the application to test the new features
3. Integrate the methods into your reporting/dashboard system
4. Consider caching results for frequently accessed date ranges
5. Add error handling specific to your application needs

## Troubleshooting

If processing fees show as $0.00:
1. Verify your Square access token has payment read permissions
2. Confirm payments exist in the date range
3. Check that payments have actual fees (some payment methods may have no fees)
4. Review Square's fee documentation for your account type

If dates don't group correctly:
1. Verify timezone settings on your server
2. Check that payment `createdAt` fields are populated
3. Ensure date range isn't too narrow
