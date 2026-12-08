package com.certainlyinstock.product_service.service;

import java.time.LocalDate;
import java.util.List;

import com.certainlyinstock.product_service.model.Inventory;
import com.certainlyinstock.product_service.model.Product;
import com.certainlyinstock.product_service.repository.InventoryRepository;
import com.certainlyinstock.product_service.repository.ProductRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class ProductService {

    private final ProductRepository repository;
    private final InventoryRepository inventoryRepository;

    public ProductService(ProductRepository repository, InventoryRepository inventoryRepository) {
        this.repository = repository;
        this.inventoryRepository = inventoryRepository;
    }

    public List<Product> findAll() {
        return repository.findAll();
    }

    public Product findById(int pid) {
        return repository.findById(pid)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
    }

    @Transactional
    public Product create(Product request) {
        Product product = new Product();
        applyFields(product, request);
        LocalDate today = LocalDate.now();
        product.setDateAdded(today);
        product.setLastUpdated(today);
        Product saved = repository.save(product);
        // Every product starts with an empty stock row; admins set stock via PUT /{pid}/stock.
        inventoryRepository.save(new Inventory(saved.getPid(), 0, false));
        return saved;
    }

    @Transactional
    public Product update(int pid, Product request) {
        Product product = findById(pid);
        applyFields(product, request);
        product.setLastUpdated(LocalDate.now());
        return repository.save(product);
    }

    /**
     * Deletes a product and its stock row. A product that still has stock is refused (409),
     * keeping the original rule that products referenced by inventory are protected.
     */
    @Transactional
    public void delete(int pid) {
        Product product = findById(pid);
        inventoryRepository.findById(pid).ifPresent(inventory -> {
            if (inventory.getQty() != null && inventory.getQty() > 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Product still has stock; set its stock to 0 before deleting it.");
            }
            inventoryRepository.delete(inventory);
        });
        repository.delete(product);
        repository.flush();
    }

    private void applyFields(Product product, Product request) {
        // Only these fields are writable; IDs and audit dates remain service-managed.
        product.setCategory(request.getCategory());
        product.setImage(request.getImage());
        product.setPrice(request.getPrice());
        product.setStatus(request.getStatus());
    }
}
