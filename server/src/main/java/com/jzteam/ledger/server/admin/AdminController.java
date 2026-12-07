package com.jzteam.ledger.server.admin;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletResponse;
import java.util.Collections;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final AdminService adminService;

    public AdminController(AdminService adminService) {
        this.adminService = adminService;
    }

    @GetMapping("/stats")
    public Map<String, Object> stats(
            @RequestHeader(value = "X-Admin-Token", required = false) String token,
            HttpServletResponse response) {
        noStore(response);
        return adminService.stats(token);
    }

    @GetMapping("/users")
    public Map<String, Object> users(
            @RequestHeader(value = "X-Admin-Token", required = false) String token,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String q,
            HttpServletResponse response) {
        noStore(response);
        return adminService.users(token, page, size, q);
    }

    @PostMapping("/ip-locations")
    public Map<String, String> ipLocations(
            @RequestHeader(value = "X-Admin-Token", required = false) String token,
            @RequestBody(required = false) Map<String, List<String>> body,
            HttpServletResponse response) {
        noStore(response);
        List<String> ips = body == null ? null : body.get("ips");
        return adminService.ipLocations(token, ips == null ? Collections.emptyList() : ips);
    }

    @GetMapping("/users/{id}/phone")
    public Map<String, Object> phone(
            @RequestHeader(value = "X-Admin-Token", required = false) String token,
            @PathVariable Long id,
            HttpServletResponse response) {
        noStore(response);
        return adminService.phone(token, id);
    }

    @PostMapping("/users/{id}/logout")
    public Map<String, Object> logout(
            @RequestHeader(value = "X-Admin-Token", required = false) String token,
            @PathVariable Long id,
            HttpServletResponse response) {
        noStore(response);
        return adminService.logoutAll(token, id);
    }

    @DeleteMapping("/users/{id}")
    public Map<String, Object> delete(
            @RequestHeader(value = "X-Admin-Token", required = false) String token,
            @PathVariable Long id,
            @RequestParam(required = false) String confirm,
            HttpServletResponse response) {
        noStore(response);
        return adminService.deleteUser(token, id, confirm);
    }

    private void noStore(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }
}
