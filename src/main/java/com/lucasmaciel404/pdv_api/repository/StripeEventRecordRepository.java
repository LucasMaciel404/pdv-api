package com.lucasmaciel404.pdv_api.repository;

import com.lucasmaciel404.pdv_api.model.StripeEventRecord;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StripeEventRecordRepository extends JpaRepository<StripeEventRecord, String> {
}
