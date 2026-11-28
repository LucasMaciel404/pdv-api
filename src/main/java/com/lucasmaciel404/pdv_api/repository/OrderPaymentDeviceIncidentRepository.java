package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.model.OrderPaymentDeviceIncidentModel;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface OrderPaymentDeviceIncidentRepository extends JpaRepository<OrderPaymentDeviceIncidentModel, UUID> {

    boolean existsByPayment_IdAndFingerprint(UUID paymentId, String fingerprint);

    List<OrderPaymentDeviceIncidentModel> findAllByPayment_IdOrderByReportedAtAsc(UUID paymentId);
}
