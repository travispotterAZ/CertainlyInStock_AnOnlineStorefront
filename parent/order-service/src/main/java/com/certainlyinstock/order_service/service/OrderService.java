package com.certainlyinstock.order_service.service;

import com.certainlyinstock.order_service.entity.Payment;
import com.certainlyinstock.order_service.repository.OrderRepository;
import jakarta.transaction.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

@Service
public class OrderService {
    private final OrderRepository orderRepository;

    public OrderService(OrderRepository orderRepository) {
        this.orderRepository = orderRepository;
    }

    public List<Payment> getAllPayments() {
        return orderRepository.findAll();
    }

    public Optional<Payment> getPaymentById(Long id) {
        return orderRepository.findById(id);
    }
    
    public List<Payment> getPaymentsByOrderId(Long orderId) {
        return orderRepository.findByOrderId(orderId);
    }

    @Transactional
    public Payment processPayment(Payment payment) {
        payment.setId(null);
        if (payment.getStatus() == null) {
            payment.setStatus("COMPLETED");
        }
        return orderRepository.save(payment);
    }

    /**
     * Replaces an existing payment's writable fields. The id and original transaction date
     * are kept; an unknown id returns 404 instead of creating a new payment.
     */
    @Transactional
    public Payment updatePayment(Long id, Payment changes) {
        Payment existing = orderRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment not found"));
        existing.setOrderId(changes.getOrderId());
        existing.setUserId(changes.getUserId());
        existing.setAmount(changes.getAmount());
        existing.setPaymentMethod(changes.getPaymentMethod());
        existing.setStatus(changes.getStatus());
        return orderRepository.save(existing);
    }

    public void deletePayment(Long id) {
        orderRepository.deleteById(id);
    }

    
}
