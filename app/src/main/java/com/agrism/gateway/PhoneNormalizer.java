package com.agrism.gateway;

/**
 * Canonicalizes phone numbers so the backend thread key is consistent.
 *
 * Example (Philippines):
 * - 09952568450 -> +639952568450
 * - +639952568450 -> +639952568450
 */
public final class PhoneNormalizer {
    private static final String DEFAULT_COUNTRY_CODE = "+63";

    private PhoneNormalizer() {
    }

    public static String normalizeForBackend(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";

        // Convert international dialing prefix "00" to "+".
        if (s.startsWith("00")) {
            String digits = stripNonDigits(s.substring(2));
            return digits.isEmpty() ? "" : ("+" + digits);
        }

        // If already E.164-ish (+...), keep it and just strip extra characters.
        if (s.startsWith("+")) {
            String digits = stripNonDigits(s.substring(1));
            return digits.isEmpty() ? "" : ("+" + digits);
        }

        // Otherwise, strip everything except digits.
        String digits = stripNonDigits(s);
        if (digits.isEmpty()) return "";

        // Common PH mobile: starts with 0 and length 11 -> +63XXXXXXXXX
        if (digits.startsWith("0") && digits.length() == 11) {
            return DEFAULT_COUNTRY_CODE + digits.substring(1);
        }

        // If it looks like "63XXXXXXXXX" without '+'
        if (digits.startsWith("63") && digits.length() == 12) {
            return "+" + digits;
        }

        // Best-effort fallback:
        // - 10 digits: assume PH landline/mobile missing leading 0
        if (digits.length() == 10) {
            return DEFAULT_COUNTRY_CODE + digits;
        }

        // Otherwise, treat it as country-less and prepend '+'.
        return "+" + digits;
    }

    /**
     * Key used for local UI storage (threads/messages).
     * If {@link #normalizeForBackend(String)} results in an empty value (e.g. alphanumeric sender),
     * we fall back to the trimmed raw value so the UI can still display it.
     */
    public static String normalizeForUiKey(String raw) {
        String backend = normalizeForBackend(raw);
        if (backend != null && !backend.isEmpty()) return backend;
        return raw == null ? "" : raw.trim();
    }

    private static String stripNonDigits(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') out.append(c);
        }
        return out.toString();
    }
}

