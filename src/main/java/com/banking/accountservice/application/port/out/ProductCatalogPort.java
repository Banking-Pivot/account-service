package com.banking.accountservice.application.port.out;

import com.banking.accountservice.domain.model.enums.AccountProduct;
import com.banking.accountservice.domain.model.vo.CatalogProduct;
import reactor.core.publisher.Mono;

/**
 * Product catalog, owned by Product Service. Always answers with the product or fails with {@code
 * DependencyUnavailableException}; it never completes empty.
 */
public interface ProductCatalogPort {

  Mono<CatalogProduct> find(AccountProduct product);
}
