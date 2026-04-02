package com.agrism.gateway;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

public class DashboardFragment extends Fragment {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = this::refreshUi;

    private final ActivityResultLauncher<Intent> requestDefaultSmsLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    result -> refreshSmsDefaultBanner());

    private MaterialCardView cardSmsDefault;
    private TextView textStatus;
    private TextView textSent;
    private TextView textFailed;
    private TextView textPending;
    private TextView textLastCheck;
    private TextView textLog;
    private TextView textLocalDbStats;
    private TextView textSyncWarning;
    private MaterialButton btnToggle;
    private MaterialButton btnForceSync;
    private MaterialButton btnSetDefaultSms;
    private MaterialButton btnServerLabel;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_dashboard, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(v, savedInstanceState);
        textStatus = v.findViewById(R.id.textStatus);
        textSent = v.findViewById(R.id.textSent);
        textFailed = v.findViewById(R.id.textFailed);
        textPending = v.findViewById(R.id.textPending);
        textLastCheck = v.findViewById(R.id.textLastCheck);
        textLog = v.findViewById(R.id.textLog);
        textLocalDbStats = v.findViewById(R.id.textLocalDbStats);
        textSyncWarning = v.findViewById(R.id.textSyncWarning);
        btnToggle = v.findViewById(R.id.btnToggleService);
        btnForceSync = v.findViewById(R.id.btnForceSync);
        cardSmsDefault = v.findViewById(R.id.cardSmsDefault);
        btnSetDefaultSms = v.findViewById(R.id.btnSetDefaultSms);
        btnServerLabel = v.findViewById(R.id.btnServerLabel);

        btnSetDefaultSms.setOnClickListener(view -> {
            try {
                Intent i = SmsRoleHelper.buildRequestDefaultSmsIntent(requireContext());
                if (i != null) {
                    requestDefaultSmsLauncher.launch(i);
                } else {
                    Toast.makeText(requireContext(), "Cannot open SMS default settings", Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                Toast.makeText(requireContext(), e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });

        btnToggle.setOnClickListener(view -> {
            try {
                if (SmsGatewayService.isServiceRunning.get()) {
                    SmsGatewayService.stop(requireContext().getApplicationContext());
                    SmsGatewayService.addLogLine("Gateway stopped (user)");
                } else {
                    SmsGatewayService.start(requireContext().getApplicationContext());
                    SmsGatewayService.addLogLine("Gateway started (user)");
                }
            } catch (Exception e) {
                SmsGatewayService.addLogLine("Toggle: " + e.getMessage());
            }
        });

        btnForceSync.setOnClickListener(v1 -> SmsGatewayService.triggerSyncNow());

        refreshSmsDefaultBanner();
    }

    private void refreshSmsDefaultBanner() {
        try {
            if (cardSmsDefault == null) return;
            if (SmsRoleHelper.isDefaultSmsApp(requireContext())) {
                cardSmsDefault.setVisibility(View.GONE);
            } else {
                cardSmsDefault.setVisibility(View.VISIBLE);
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshSmsDefaultBanner();
        handler.post(ticker);
    }

    @Override
    public void onPause() {
        handler.removeCallbacks(ticker);
        super.onPause();
    }

    private void refreshUi() {
        try {
            if (getView() == null) return;
            boolean on = SmsGatewayService.isServiceRunning.get();
            textStatus.setText(on ? "Running (foreground service)" : "Stopped");
            textSent.setText("Sent: " + SmsGatewayService.sentCount.get());
            textFailed.setText("Failed: " + SmsGatewayService.failedCount.get());
            textPending.setText("Pending (last poll): " + SmsGatewayService.pendingCount);
            textLastCheck.setText("Last check: " + SmsGatewayService.lastCheck);
            textLog.setText(SmsGatewayService.getLogText());
            updateLocalStats();
            btnToggle.setText(on ? R.string.stop_service : R.string.start_service);

            String baseUrl = GatewayPrefs.getBaseUrl(requireContext());
            if (baseUrl.equalsIgnoreCase(GatewayPrefs.SERVER_LIVE)) {
                btnServerLabel.setText("● LIVE");
                btnServerLabel.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                        androidx.core.content.ContextCompat.getColor(requireContext(), R.color.server_live_label_bg)));
            } else if (baseUrl.equalsIgnoreCase(GatewayPrefs.SERVER_PREVIEW)) {
                btnServerLabel.setText("● PREVIEW");
                btnServerLabel.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                        androidx.core.content.ContextCompat.getColor(requireContext(), R.color.server_preview_label_bg)));
            } else {
                btnServerLabel.setText("● CUSTOM");
                btnServerLabel.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                        androidx.core.content.ContextCompat.getColor(requireContext(), R.color.secondary_green)));
            }
        } catch (Exception ignored) {
        }
        handler.postDelayed(ticker, 1000);
    }

    private void updateLocalStats() {
        try {
            LocalMessageDatabase db = SmsGatewayService.getLocalDb();
            if (db == null) return;
            new Thread(() -> {
                try {
                    LocalMessageDao dao = db.localMessageDao();
                    int all = dao.countAll();
                    int pending = dao.countPending(
                            LocalMessage.Status.PENDING_SYNC,
                            LocalMessage.Status.SENT_PENDING_SYNC,
                            LocalMessage.Status.PENDING_SEND
                    );
                    int failed = dao.countFailed(LocalMessage.Status.SYNC_FAILED, LocalMessage.Status.FAILED_SEND);
                    requireActivity().runOnUiThread(() -> {
                        textLocalDbStats.setText("Local DB: " + all + " messages (" + pending
                                + " pending sync, " + failed + " failed)");
                        if (failed > 0) {
                            textSyncWarning.setVisibility(View.VISIBLE);
                            textSyncWarning.setText(failed + " messages failed to sync - tap Force Sync Now to retry");
                            textSyncWarning.setOnClickListener(v -> SmsGatewayService.triggerSyncNow());
                        } else {
                            textSyncWarning.setVisibility(View.GONE);
                            textSyncWarning.setOnClickListener(null);
                        }
                    });
                } catch (Exception ignored) {
                }
            }, "dashboard-local-stats").start();
        } catch (Exception ignored) {
        }
    }
}
