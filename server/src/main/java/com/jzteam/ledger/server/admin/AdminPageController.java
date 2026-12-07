package com.jzteam.ledger.server.admin;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** 让 /admin 直接打开静态管理页，不用记 /admin.html */
@Controller
public class AdminPageController {

    @GetMapping({"/admin", "/admin/"})
    public String admin() {
        return "forward:/admin.html";
    }
}
