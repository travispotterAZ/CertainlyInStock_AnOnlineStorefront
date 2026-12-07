package com.certainlyinstock.product_service.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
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
 * stock is lowered, or nothing is.</li>
 * <li>An event id that was already recorded is a redelivery (for example, the database commit
 * succeeded but the JMS commit did not), so the stock is left alone. Its recorded shortages are
 * returned again, so a StockShortage message that was never sent gets sent now.</li>
 * <li>Each inventory row is locked while it is changed, so two orders (or an admin stock update)
 * at the same moment don't overwrite each other.</li>
 * <li>Stock never goes below 0. An item that asks for more than the stock held (possible on
 * backorder, or when two checkouts race for the last units) takes what is left and is reported
 * as a {@link Shortage}; so is a product that no longer has an inventory row. The caller tells
 * order-service, which marks the order UNFULFILLED.</li>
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

        List<Shortage> shortages = new ArrayList<>();
        if (event.items() != null) {
            for (OrderPlacedEvent.Item item : event.items()) {
                decrement(event.orderId(), item, shortages);
            }
        }
        processed.setShortages(encode(shortages));
        return new Result(true, List.copyOf(shortages));
    }

    private void decrement(Long orderId, OrderPlacedEvent.Item item, List<Shortage> shortages) {
        if (item.productId() == null || item.quantity() == null || item.quantity() <= 0) {
            log.warn("Order {} has an invalid item {}; skipping it", orderId, item);
            return;
        }
        int pid = Math.toIntExact(item.productId());
        Inventory inventory = inventoryRepository.findByIdForUpdate(pid).orElse(null);
        if (inventory == null) {
            log.warn("Order {}: product {} has no inventory row; it cannot be fulfilled", orderId, pid);
            shortages.add(new Shortage(item.productId(), item.quantity(), 0));
            return;
        }
        int before = Math.max(inventory.getQty() == null ? 0 : inventory.getQty(), 0);
        int after = before - item.quantity();
        if (after < 0) {
            log.warn("Order {}: product {} had {} in stock but {} were ordered; stock set to 0", orderId, pid,
                    before, item.quantity());
            shortages.add(new Shortage(item.productId(), item.quantity(), before));
            after = 0;
        }
        inventory.setQty(after);
        log.info("Order {}: product {} stock {} -> {}", orderId, pid, before, after);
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
