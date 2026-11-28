package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.model.EstablishmentInfinitePayConfig;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface EstablishmentInfinitePayConfigRepository extends JpaRepository<EstablishmentInfinitePayConfig, UUID> {

    Optional<EstablishmentInfinitePayConfig> findByEstablishment_IdAndActiveTrue(UUID establishmentId);
}
