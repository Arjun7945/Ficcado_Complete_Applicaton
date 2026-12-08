package com.aps.ficcado_crm_backend.service;

import com.aps.ficcado_crm_backend.dto.SaleDto;
import com.aps.ficcado_crm_backend.dto.SaleDto.SaleListFilter;
import com.aps.ficcado_crm_backend.entity.Sale;
import com.aps.ficcado_crm_backend.entity.enums.SaleSource;
import com.aps.ficcado_crm_backend.mapper.SaleMapper;
import com.aps.ficcado_crm_backend.repository.SaleRepository;
import com.aps.ficcado_crm_backend.repository.SaleSpecifications;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Read side of the sales list (C3/C5): one filtered, sorted page and the per-source tab counts.
 * Kept apart from SaleService (the sale lifecycle) because the counts need a Criteria GROUP BY query.
 */
@Service
@RequiredArgsConstructor
public class SaleQueryService {

    private final SaleRepository saleRepository;
    private final EntityManager entityManager;

    @Transactional(readOnly = true)
    public SaleDto.SalePageResponse page(SaleListFilter filter, Pageable pageable) {
        Page<Sale> page = saleRepository.findAll(SaleSpecifications.matching(filter, true), pageable);
        return new SaleDto.SalePageResponse(
                page.getContent().stream().map(SaleMapper::toResponse).toList(),
                page.getTotalElements(), page.getNumber(), page.getSize(), page.getTotalPages());
    }

    /** Count per source with every filter except the source applied, in one GROUP BY query. ALL is their sum. */
    @Transactional(readOnly = true)
    public Map<String, Long> countsBySource(SaleListFilter filter) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Tuple> query = cb.createTupleQuery();
        Root<Sale> root = query.from(Sale.class);
        query.multiselect(root.get("saleSource"), cb.count(root))
                .where(SaleSpecifications.matching(filter, false).toPredicate(root, query, cb))
                .groupBy(root.get("saleSource"));

        Map<String, Long> counts = new LinkedHashMap<>();
        counts.put("ALL", 0L);
        for (SaleSource source : SaleSource.values()) {
            counts.put(source.name(), 0L);
        }
        for (Tuple row : entityManager.createQuery(query).getResultList()) {
            long count = row.get(1, Long.class);
            counts.put(row.get(0, SaleSource.class).name(), count);
            counts.merge("ALL", count, Long::sum);
        }
        return counts;
    }
}
