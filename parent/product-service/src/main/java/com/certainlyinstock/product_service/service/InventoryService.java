package com.certainlyinstock.product_service.service;

import com.certainlyinstock.product_service.dto.StockRequest;
import com.certainlyinstock.product_service.model.Inventory;
import com.certainlyinstock.product_service.repository.InventoryRepository;
import com.certainlyinstock.product_service.repository.ProductRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class InventoryService {

    private final InventoryRepository inventoryRepository;
    private final ProductRepository productRepository;

    public InventoryService(InventoryRepository inventoryRepository, ProductRepository productRepository) {
        this.inventoryRepository = inventoryRepository;
        this.productRepository = productRepository;
    }

    /**
     * Current stock for a product. A product created before inventory existed may have no
     * row yet; it is reported as zero stock (without writing anything).
     */
    public Inventory getStock(int pid) {
        requireProduct(pid);
        return inventoryRepository.findById(pid).orElseGet(() -> new Inventory(pid, 0, false));
    }

    /** Sets a product's stock level (admin), creating the row if it is missing. */
    @Transactional
    public Inventory setStock(int pid, StockRequest request) {
        requireProduct(pid);
        if (request == null || request.qty() == null || request.qty() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "qty is required and must be 0 or more");
        }
        boolean backorder = Boolean.TRUE.equals(request.backorder());
        return inventoryRepository.save(new Inventory(pid, request.qty(), backorder));
    }

    private void requireProduct(int pid) {
        if (!productRepository.existsById(pid)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
    }
}
