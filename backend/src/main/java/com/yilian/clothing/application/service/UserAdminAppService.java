package com.yilian.clothing.application.service;

import com.yilian.clothing.common.BizException;
import com.yilian.clothing.common.ResultCode;
import com.yilian.clothing.domain.model.Operator;
import com.yilian.clothing.domain.model.Role;
import com.yilian.clothing.domain.repository.SupportRepository;
import com.yilian.clothing.infrastructure.security.AuthContext;
import com.yilian.clothing.infrastructure.security.PasswordHasher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 员工账号管理（Q6/Q13：店主 2 人 + 店员 2 人，3–5 人使用）。
 *
 * <p>只有店主（user:manage）能调；店主不能停用自己，避免把店锁死。</p>
 */
@Service
public class UserAdminAppService {

    private final SupportRepository supportRepository;
    private final PasswordHasher passwordHasher;

    public UserAdminAppService(SupportRepository supportRepository, PasswordHasher passwordHasher) {
        this.supportRepository = supportRepository;
        this.passwordHasher = passwordHasher;
    }

    public Map<String, Long> create(String phone, String password, String nickname, String role) {
        Operator op = operator();
        validatePhone(phone);
        validatePassword(password);
        if (nickname == null || nickname.isBlank() || nickname.strip().length() > 32) {
            throw BizException.of(ResultCode.PARAM_ERROR, "姓名 1–32 个字");
        }
        Role r;
        try {
            r = Role.of(role);
        } catch (IllegalArgumentException e) {
            throw BizException.of(ResultCode.PARAM_ERROR, "角色只能是 OWNER 或 CLERK");
        }
        try {
            long id = supportRepository.insertUser(op.shopId(), phone, passwordHasher.hash(password),
                    nickname.strip(), r.name());
            return Map.of("id", id);
        } catch (DuplicateKeyException e) {
            throw BizException.of(ResultCode.CONFLICT, "该手机号已注册");
        }
    }

    public void setEnabled(long userId, boolean enabled) {
        Operator op = operator();
        if (!enabled && op.id() == userId) {
            throw BizException.of(ResultCode.PARAM_ERROR, "不能停用自己的账号");
        }
        if (supportRepository.updateUserStatus(op.shopId(), userId, enabled ? 1 : 0) == 0) {
            throw BizException.of(ResultCode.NOT_FOUND, "员工不存在");
        }
    }

    public void resetPassword(long userId, String password) {
        Operator op = operator();
        validatePassword(password);
        if (supportRepository.updateUserPassword(op.shopId(), userId, passwordHasher.hash(password)) == 0) {
            throw BizException.of(ResultCode.NOT_FOUND, "员工不存在");
        }
    }

    private static void validatePhone(String phone) {
        if (phone == null || !phone.matches("1[0-9]{10}")) {
            throw BizException.of(ResultCode.PARAM_ERROR, "手机号必须是 11 位");
        }
    }

    private static void validatePassword(String password) {
        if (password == null || password.length() < 8 || password.length() > 128) {
            throw BizException.of(ResultCode.PARAM_ERROR, "密码至少 8 位");
        }
    }

    private Operator operator() {
        Operator op = AuthContext.current();
        if (op == null) {
            throw BizException.of(ResultCode.UNAUTHORIZED);
        }
        return op;
    }
}
