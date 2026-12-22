package com.example.service.manager.customer;

import com.example.dto.admin.response.page.PageResponse;
import com.example.dto.manager.request.customer.ManagerCustomerRequest;
import com.example.dto.manager.response.customer.ManagerCustomerDetailResponse;
import com.example.dto.manager.response.customer.ManagerCustomerResponse;
import com.example.entity.Customer;
import com.example.exception.ResourceNotFoundException;
import com.example.mapper.manager.ManagerCustomerMapper;
import com.example.repository.CustomerRepository;
import com.example.repository.OrderRepository;
import com.example.service.manager.order.ManagerOrderRestFullService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class ManagerCustomerService {

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private ManagerOrderRestFullService managerOrderRestFullService;

    @Autowired
    private ManagerCustomerMapper managerCustomerMapper;

    public Mono<PageResponse<ManagerCustomerResponse>> getAll(String q, Pageable pageable) {
        String normalized = (q == null || q.isBlank()) ? null : q.trim();
        return customerRepository.countBy(normalized)
                .flatMap(total ->
                        customerRepository.findAllBy(normalized, pageable.getPageSize(), pageable.getOffset())
                                .flatMapSequential(customer ->
                                        orderRepository.countByCustomerId(customer.getId())
                                                .map(count -> {
                                                    ManagerCustomerResponse resp = managerCustomerMapper.toResponse(customer);
                                                    resp.setOrdersCount(count);
                                                    return resp;
                                                })
                                )
                                .collectList()
                                .map(list -> PageResponse.of(list, pageable.getPageNumber(), pageable.getPageSize(), total))
                );
    }

    public Flux<ManagerCustomerResponse> search(String q, int limit) {
        String normalized = (q == null || q.isBlank()) ? null : q.trim();
        int safeLimit = Math.min(Math.max(limit, 1), 30);
        return customerRepository.searchByTerm(normalized, safeLimit)
                .map(managerCustomerMapper::toResponse);
    }

    public Mono<ManagerCustomerDetailResponse> getById(Long id) {
        return customerRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Customer not found with id: " + id)))
                .flatMap(customer ->
                        managerOrderRestFullService.getOrdersByCustomerIdFull(customer.getId())
                                .map(orders -> {
                                    ManagerCustomerDetailResponse resp = managerCustomerMapper.toDetailResponse(customer);
                                    resp.setOrders(orders);
                                    return resp;
                                })
                );
    }

    public Mono<ManagerCustomerResponse> create(ManagerCustomerRequest request) {
        normalizeRequest(request);
        return validateGuestAccountAvailable(request.getGuestAccountUsername(), null)
                .then(Mono.defer(() -> {
                    Customer entity = managerCustomerMapper.toEntity(request);
                    return customerRepository.save(entity);
                }))
                .map(saved -> {
                    ManagerCustomerResponse resp = managerCustomerMapper.toResponse(saved);
                    resp.setOrdersCount(0L);
                    return resp;
                });
    }

    public Mono<ManagerCustomerResponse> update(Long id, ManagerCustomerRequest request) {
        normalizeRequest(request);
        return customerRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Customer not found with id: " + id)))
                .flatMap(customer -> validateGuestAccountAvailable(request.getGuestAccountUsername(), id)
                        .then(Mono.defer(() -> {
                            managerCustomerMapper.updateEntity(request, customer);
                            return customerRepository.save(customer);
                        })))
                .flatMap(saved ->
                        orderRepository.countByCustomerId(saved.getId())
                                .map(count -> {
                                    ManagerCustomerResponse resp = managerCustomerMapper.toResponse(saved);
                                    resp.setOrdersCount(count);
                                    return resp;
                                })
                );
    }

    public Mono<Void> delete(Long id) {
        return customerRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Customer not found with id: " + id)))
                .flatMap(customer -> customerRepository.deleteById(id));
    }

    private Mono<Void> validateGuestAccountAvailable(String guestAccountUsername, Long currentCustomerId) {
        if (guestAccountUsername == null || guestAccountUsername.isBlank()) {
            return Mono.empty();
        }
        return customerRepository.findFirstByGuestAccountUsername(guestAccountUsername)
                .flatMap(existing -> {
                    if (currentCustomerId != null && currentCustomerId.equals(existing.getId())) {
                        return Mono.empty();
                    }
                    return Mono.error(new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Esta cuenta guest ya está asociada al cliente \"" + existing.getName() + "\" (#" + existing.getId() + ")."
                    ));
                });
    }

    private void normalizeRequest(ManagerCustomerRequest request) {
        if (request.getName() != null) request.setName(request.getName().trim());
        if (request.getAlias() != null) request.setAlias(request.getAlias().trim());
        if (request.getAddress() != null) request.setAddress(request.getAddress().trim());
        if (request.getDni() != null) request.setDni(request.getDni().trim());
        if (request.getGuestAccountUsername() != null) {
            String v = request.getGuestAccountUsername().trim();
            request.setGuestAccountUsername(v.isEmpty() ? null : v);
        }
        if (request.getGuestAccountEmail() != null) {
            String v = request.getGuestAccountEmail().trim();
            request.setGuestAccountEmail(v.isEmpty() ? null : v);
        }
        if (request.getGuestAccountUsername() == null) {
            request.setGuestAccountEmail(null);
        }
    }
}
