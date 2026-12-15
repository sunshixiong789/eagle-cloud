package com.eagle.auth.core.infrastructure.external;

import java.util.HashMap;
import java.util.Map;

final class FakeSmsCodeStore implements SmsCodeStore {
    private final Map<String, String> attempts = new HashMap<>();
    private final Map<String, String> codes = new HashMap<>();

    @Override
    public boolean reserve(String phone, String code, String attempt) {
        if (attempts.putIfAbsent(phone, attempt) != null) {
            return false;
        }
        codes.put(phone, code);
        return true;
    }

    @Override
    public void cancel(String phone, String attempt) {
        if (attempts.remove(phone, attempt)) {
            codes.remove(phone);
        }
    }

    @Override
    public boolean consume(String phone, String code) {
        return codes.remove(phone, code);
    }
}
