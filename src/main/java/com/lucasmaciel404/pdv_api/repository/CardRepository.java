package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.model.CardModel;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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

    /**
     * Cartão do estabelecimento com lock de escrita (SELECT ... FOR UPDATE),
     * para serializar o uso do mesmo cartão em comandas diferentes.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CardModel c where c.cardCode = :cardCode and c.establishment.id = :establishmentId")
    Optional<CardModel> lockByCardCodeAndEstablishmentId(
            @Param("cardCode") String cardCode,
            @Param("establishmentId") UUID establishmentId
    );
}
