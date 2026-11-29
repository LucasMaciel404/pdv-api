package com.lucasmaciel404.pdv_api.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@NoArgsConstructor
@Entity
@Table(name = "users")
@Getter
@Setter
public class UserModel {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, unique = true, length = 100)
    private String email;

    @Column(nullable = false)
    @JsonIgnore
    private String password;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private UserRoleEnum role;

    private Boolean active;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @OneToMany(mappedBy = "user")
    @JsonIgnore
    private List<UserEstablishment> establishments;

    @Column(name = "stripe_customer_id")
    private String stripeCustomerId;

    private String subscriptionId;

    private Boolean subscriptionActive;

    @Column(name = "subscription_date")
    private LocalDateTime subscriptionDate;

    /**
     * Última troca de senha (V14). Tokens emitidos antes deste instante são
     * recusados pelo filtro JWT. Nunca exposto nas respostas.
     */
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "password_changed_at")
    private java.time.Instant passwordChangedAt;

    @PrePersist
    private void prePersist() {
        if (active == null) active = true;

        if (subscriptionActive == null) {
            subscriptionActive = false;
        } else if (subscriptionActive && subscriptionDate == null) {
            subscriptionDate = LocalDateTime.now();
        }
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
