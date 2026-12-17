package com.example.mapper.manager;

import com.example.dto.manager.request.customer.ManagerCustomerRequest;
import com.example.dto.manager.response.customer.ManagerCustomerDetailResponse;
import com.example.dto.manager.response.customer.ManagerCustomerResponse;
import com.example.entity.Customer;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface ManagerCustomerMapper {

    @Mapping(target = "ordersCount", ignore = true)
    @Mapping(target = "createdAt", source = "createdAt")
    @Mapping(target = "updatedAt", source = "updatedAt")
    ManagerCustomerResponse toResponse(Customer entity);

    @Mapping(target = "orders", ignore = true)
    @Mapping(target = "createdAt", source = "createdAt")
    @Mapping(target = "updatedAt", source = "updatedAt")
    ManagerCustomerDetailResponse toDetailResponse(Customer entity);

    Customer toEntity(ManagerCustomerRequest request);

    void updateEntity(ManagerCustomerRequest request, @MappingTarget Customer entity);
}
