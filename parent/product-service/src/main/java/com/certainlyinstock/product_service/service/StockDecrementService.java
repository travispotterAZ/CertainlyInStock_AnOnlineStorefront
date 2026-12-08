package com.certainlyinstock.product_service.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.certainlyinstock.product_service.messaging.OrderPlacedEvent;
import com.certainlyinstock.product_service.messaging.StockShortageEvent.Shortage;
import com.certainlyinstock.product_service.model.Inventory;
import com.certainlyinstock.product_service.model.ProcessedOrderEvent;
import com.certainlyinstock.product_service.repository.InventoryRepository;
import com.certainlyinstock.product_service.repository.ProcessedOrderEventRepository;

/**
 * Applies an OrderPlaced message to the stock levels, once.
 *
 * <ul>
 * <li>Everything happens in one database transaction: the event id is recorded and every item's
 * stock is lowered, or none is.</li>
 * <li>An event id that was already recorded is a redelivery (for example, the database commit
 * succeeded but the JMS commit did not), so the stock is left alone. Its recorded shortages are
 * returned again, so a StockShortage message that was never sent gets sent now.</li>
 * <li>Each inventory row is locked while it is changed, so two orders (or an admin stock update)
 * at the same moment don't overwrite each other.</li>
 * <li><b>All or nothing</b>: if any item asks for more than the stock held (two checkouts raced
 * for the last units), or its product no longer has an inventory row, no stock changes at all
 * and each such item is reported as a {@link Shortage}. The caller publishes StockShortage;
 * order-service marks the order UNFULFILLED and refunds it, so taking stock for its other items
 * would lose those units. Stock therefore never goes below 0.</li>
 * </ul>
 */
@Service
public class StockDecrementService {

    private static final Logger log = LoggerFactory.getLogger(StockDecrementService.class);

    private final InventoryRepository inventoryRepository;
    private final ProcessedOrderEventRepository processedEvents;

    public StockDecrementService(InventoryRepository inventoryRepository,
            ProcessedOrderEventRepository processedEvents) {
        this.inventoryRepository = inventoryRepository;
        this.processedEvents = processedEvents;
    }

    /**
     * Outcome of {@link #apply}: whether the event was new, and the items that were short. For an
     * event that was already applied, the shortages recorded the first time.
     */
    public record Result(boolean applied, List<Shortage> shortages) {

        public boolean hasShortages() {
            return !shortages.isEmpty();
        }
    }

    @Transactional
    public Result apply(OrderPlacedEvent event) {
        ProcessedOrderEvent seen = processedEvents.findById(event.eventId()).orElse(null);
        if (seen != null) {
            log.info("OrderPlaced event {} (order {}) was already applied; skipping", event.eventId(),
                    event.orderId());
            // Report the shortages again: the StockShortage message may not have been sent.
            return new Result(false, decode(seen.getShortages()));
        }
        // Inserted first: if the same event is being handled concurrently, one of the two inserts
        // fails on the primary key, that transaction rolls back and its redelivery is skipped.
        ProcessedOrderEvent processed = processedEvents.saveAndFlush(
                new ProcessedOrderEvent(event.eventId(), event.orderId(), Instant.now(), null));

        List<Shortage> shortages = applyAllOrNothing(event);
        processed.setShortages(encode(shortages));
        return new Result(true, shortages);
    }

    /**
     * Locks every ordered product's stock row, checks that all of them cover the order, and only
     * then lowers them. If any item is short, no stock changes and the shortages are returned.
     */
    private List<Shortage> applyAllOrNothing(OrderPlacedEvent event) {
        Long orderId = event.orderId();
        // Quantity per product, in product id order so concurrent orders lock rows in the same
        // order and cannot deadlock.
        Map<Integer, Integer> wanted = new TreeMap<>();
        if (event.items() != null) {
            for (OrderPlacedEvent.Item item : event.items()) {
                if (item.productId() == null || item.quantity() == null || item.quantity() <= 0) {
                    log.warn("Order {} has an invalid item {}; skipping it", orderId, item);
                    continue;
                }
                wanted.merge(Math.toIntExact(item.productId()), item.quantity(), Integer::sum);
            }
        }

        Map<Integer, Inventory> rows = new LinkedHashMap<>();
        List<Shortage> shortages = new ArrayList<>();
        wanted.forEach((pid, quantity) -> {
            Inventory inventory = inventoryRepository.findByIdForUpdate(pid).orElse(null);
            int available = inventory == null || inventory.getQty() == null ? 0 : Math.max(inventory.getQty(), 0);
            if (inventory == null) {
                log.warn("Order {}: product {} has no inventory row", orderId, pid);
            }
            if (available < quantity) {
                shortages.add(new Shortage(pid.longValue(), quantity, available));
            } else {
                rows.put(pid, inventory);
            }
        });

        if (!shortages.isEmpty()) {
            log.warn("Order {} cannot be fulfilled, stock left unchanged: {}", orderId, shortages);
            return List.copyOf(shortages);
        }
        rows.forEach((pid, inventory) -> {
            int before = inventory.getQty();
            inventory.setQty(before - wanted.get(pid));
            log.info("Order {}: product {} stock {} -> {}", orderId, pid, before, inventory.getQty());
        });
        return List.of();
    }

    private static String encode(List<Shortage> shortages) {
        if (shortages.isEmpty()) {
            return null;
        }
        return shortages.stream()
                .map(sh -> sh.productId() + ":" + sh.requested() + ":" + sh.available())
                .collect(Collectors.joining(","));
    }

    private static List<Shortage> decode(String shortages) {
        if (shortages == null || shortages.isBlank()) {
            return List.of();
        }
        return Arrays.stream(shortages.split(","))
                .map(entry -> entry.split(":"))
                .map(f -> new Shortage(Long.valueOf(f[0]), Integer.valueOf(f[1]), Integer.valueOf(f[2])))
                .toList();
    }
}
