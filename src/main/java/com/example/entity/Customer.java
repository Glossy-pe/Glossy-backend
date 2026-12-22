package com.example.entity;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Table;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Table("customer")
public class Customer extends Auditable {

    @Id
    private Long id;

    private String name;

    private String alias;

    private String address;

    private String dni;

    private String guestAccountUsername;

    private String guestAccountEmail;
}
