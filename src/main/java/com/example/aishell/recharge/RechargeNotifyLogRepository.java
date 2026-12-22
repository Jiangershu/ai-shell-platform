package com.example.aishell.recharge;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RechargeNotifyLogRepository extends JpaRepository<RechargeNotifyLog, Long> {

    List<RechargeNotifyLog> findByOrderNoOrderByCreatedAtDesc(String orderNo);
}
