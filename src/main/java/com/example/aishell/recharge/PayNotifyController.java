package com.example.aishell.recharge;

import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PayNotifyController {

    private final RechargeService rechargeService;

    public PayNotifyController(RechargeService rechargeService) {
        this.rechargeService = rechargeService;
    }

    @PostMapping("/api/pay/notify/external")
    public String notify(@RequestParam Map<String, String> params) {
        return rechargeService.handleNotify(params, String.valueOf(params));
    }
}
