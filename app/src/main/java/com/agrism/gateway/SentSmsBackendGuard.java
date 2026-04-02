package com.agrism.gateway;

import java.util.concurrent.ConcurrentHashMap;
import java.util.Locale;

/**
 * Prevents double-sync:
 * - Backend-queued SMS sends (SmsGatewayService) also appear in the native
 *   SMS "sent" provider.
 * - SentSmsObserver should ignore those so the backend isn't duplicated.
 */
public final class SentSmsBackendGuard {
    private static final long WINDOW_MS = 60_000L;

    // Local in-memory set of queue IDs recently sent by gateway processor.
    private static final ConcurrentHashMap<String, Long> recentQueueIds = new ConcurrentHashMap<>();
    // Local in-memory fingerprints for sent rows to suppress observer double-posting.
    private static final ConcurrentHashMap<String, Long> recentMessageFingerprints = new ConcurrentHashMap<>();

    private SentSmsBackendGuard() {
    }

    public static void recordBackendSend(String queueId, String phone, String body) {
        long now = System.currentTimeMillis();
        trimOld(now);

        if (queueId != null && !queueId.trim().isEmpty()) {
            recentQueueIds.put(queueId.trim(), now);
        }

        if (phone == null) return;
        String p = PhoneNormalizer.normalizeForBackend(phone);
        if (p == null || p.isEmpty()) {
            p = PhoneNormalizer.normalizeForUiKey(phone);
        }
        if (p == null || p.isEmpty()) return;

        String normalizedBody = body != null ? body.trim() : "";
        String fp = fingerprint(p, normalizedBody);
        if (!fp.isEmpty()) {
            recentMessageFingerprints.put(fp, now);
        }
    }

    public static boolean hasQueueId(String queueId) {
        if (queueId == null || queueId.trim().isEmpty()) return false;
        trimOld(System.currentTimeMillis());
        return recentQueueIds.containsKey(queueId.trim());
    }

    public static boolean shouldSkipBecauseBackendSend(String phone, String body, long smsDateMs) {
        if (phone == null || smsDateMs <= 0) return false;
        trimOld(System.currentTimeMillis());

        String p = PhoneNormalizer.normalizeForBackend(phone);
        if (p == null || p.isEmpty()) {
            p = PhoneNormalizer.normalizeForUiKey(phone);
        }
        if (p == null || p.isEmpty()) return false;

        String normalizedBody = body != null ? body.trim() : "";
        String fp = fingerprint(p, normalizedBody);
        if (fp.isEmpty()) return false;
        Long fpAt = recentMessageFingerprints.get(fp);
        return fpAt != null && Math.abs(smsDateMs - fpAt) <= WINDOW_MS;
    }

    private static String fingerprint(String normalizedPhone, String body) {
        if (normalizedPhone == null || normalizedPhone.isEmpty()) return "";
        String b = body != null ? body.toLowerCase(Locale.US) : "";
        return normalizedPhone + "|" + b;
    }

    private static void trimOld(long now) {
        long cutoff = now - WINDOW_MS;
        recentQueueIds.entrySet().removeIf(e -> e.getValue() == null || e.getValue() < cutoff);
        recentMessageFingerprints.entrySet().removeIf(e -> e.getValue() == null || e.getValue() < cutoff);
    }
}

