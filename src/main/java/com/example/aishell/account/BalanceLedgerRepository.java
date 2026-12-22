package com.example.aishell.account;

import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BalanceLedgerRepository extends JpaRepository<BalanceLedger, Long> {

    Page<BalanceLedger> findByUserIdOrderByCreatedAtDesc(Long userId, Pageable pageable);

    List<BalanceLedger> findByUserIdAndOrderNoOrderByCreatedAtDesc(Long userId, String orderNo);
}
