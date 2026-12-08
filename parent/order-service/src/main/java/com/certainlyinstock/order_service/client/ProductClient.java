package com.certainlyinstock.order_service.client;

import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.certainlyinstock.order_service.dto.ProductView;
import com.certainlyinstock.order_service.dto.StockView;

/**
 * Reads products and stock levels from product-service, found through Eureka. Both endpoints
 * are public, but the caller's token is forwarded anyway, like every service-to-service call
 * made on a user's behalf.
 */
@Component
public class ProductClient {

	private static final String PRODUCT = "/certainlyinstock/product-service/products/{pid}";

	private final RestClient productRestClient;

	public ProductClient(RestClient productRestClient) {
		this.productRestClient = productRestClient;
	}

	public ProductView getProduct(long pid) {
		return productRestClient.get().uri(PRODUCT, pid).retrieve().body(ProductView.class);
	}

	public StockView getStock(long pid) {
		return productRestClient.get().uri(PRODUCT + "/stock", pid).retrieve().body(StockView.class);
	}
}
