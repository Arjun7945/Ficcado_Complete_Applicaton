package com.aps.ficcado_crm_backend.repository;

import com.aps.ficcado_crm_backend.entity.SaleStatusHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SaleStatusHistoryRepository extends JpaRepository<SaleStatusHistory, Long> {

    List<SaleStatusHistory> findBySaleIdOrderByChangedAtAscIdAsc(Long saleId);
}
