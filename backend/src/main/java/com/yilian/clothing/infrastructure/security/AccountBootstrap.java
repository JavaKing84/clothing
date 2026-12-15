package com.yilian.clothing.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yilian.clothing.domain.model.Role;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;

@Component
@ConditionalOnProperty(name = "app.bootstrap.enabled", matchIfMissing = true)
public class AccountBootstrap implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final PasswordHasher passwords;
    private final ObjectMapper json;
    private final String accountConfig;

    public AccountBootstrap(JdbcTemplate jdbc, PasswordHasher passwords, ObjectMapper json,
                            @Value("${app.bootstrap.accounts:[]}") String accountConfig) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.json = json;
        this.accountConfig = accountConfig;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        Account[] accounts;
        try {
            accounts = json.readValue(accountConfig, Account[].class);
        } catch (Exception ignored) {
            throw new IllegalStateException("BOOTSTRAP_ACCOUNTS 必须是账号 JSON 数组");
        }
        if (accounts == null || accounts.length > 20) {
            throw new IllegalStateException("BOOTSTRAP_ACCOUNTS 应包含 0 到 20 个账号");
        }
        // 所有实例先锁同一门店行；再次启动时不覆盖数据库中的账号、密码和角色。
        jdbc.queryForObject("SELECT id FROM sys_shop WHERE id = 1 FOR UPDATE", Long.class);
        var seen = new HashSet<String>();
        for (Account a : accounts) {
            if (a == null || a.phone == null || !a.phone.matches("1[0-9]{10}") || !seen.add(a.phone)
                    || a.password == null || a.password.isBlank() || a.password.length() < 12 || a.password.length() > 128
                    || a.nickname == null || a.nickname.isBlank() || a.nickname.length() > 32
                    || a.role == null) {
                throw new IllegalStateException("初始化账号需使用唯一 11 位手机号、12–128 位密码、昵称和 OWNER/CLERK 角色");
            }
            if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE phone = ?", Long.class, a.phone) == 0) {
                jdbc.update("INSERT INTO sys_user (phone, password, nickname, role, shop_id) VALUES (?, ?, ?, ?, 1)",
                        a.phone, passwords.hash(a.password), a.nickname.strip(), a.role.name());
            }
        }
        if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE shop_id = 1 AND role = 'OWNER' AND status = 1 AND del_flag = 0", Long.class) == 0) {
            throw new IllegalStateException("请在 BOOTSTRAP_ACCOUNTS 中配置至少一个未使用手机号的店主");
        }
    }

    private record Account(String phone, String password, String nickname, Role role) {}
}
