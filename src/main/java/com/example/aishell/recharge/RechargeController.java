package com.example.aishell.recharge;

import com.example.aishell.auth.UserContext;
import com.example.aishell.common.PageResponse;
import com.example.aishell.recharge.dto.CreateRechargeRequest;
import com.example.aishell.recharge.dto.RechargeOrderView;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/recharge")
public class RechargeController {

    private final RechargeService rechargeService;

    public RechargeController(RechargeService rechargeService) {
        this.rechargeService = rechargeService;
    }

    @PostMapping("/create")
    public RechargeOrderView create(@Valid @RequestBody CreateRechargeRequest request) {
        return rechargeService.createRecharge(UserContext.require(), request.amount(), request.channel());
    }

    @GetMapping("/orders")
    public PageResponse<RechargeOrderView> orders(@RequestParam(defaultValue = "0") int page,
                                                  @RequestParam(defaultValue = "10") int size) {
        return rechargeService.listOrders(UserContext.require(), page, size);
    }
}
