package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.model.CardModel;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Cartões sempre são buscados dentro de um estabelecimento. Não existe busca
 * global por código: o mesmo código não pode alcançar outro estabelecimento.
 */
public interface CardRepository extends JpaRepository<CardModel, UUID> {
    Optional<CardModel> findByIdAndEstablishmentId(
            UUID id,
            UUID establishmentId
    );
    List<CardModel> findByEstablishmentId(UUID establishmentId);
    Optional<CardModel> findByCardCodeAndEstablishmentId(
            String cardCode,
            UUID establishmentId
    );
}
