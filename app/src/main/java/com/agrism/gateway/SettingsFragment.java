package com.agrism.gateway;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;

public class SettingsFragment extends Fragment {

    private final ActivityResultLauncher<Intent> requestDefaultSmsLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> { });
    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(v, savedInstanceState);
        TextInputEditText url = v.findViewById(R.id.editServerUrl);
        MaterialButton save = v.findViewById(R.id.btnSaveUrl);
        MaterialButton btnServerLive = v.findViewById(R.id.btnServerLive);
        MaterialButton btnServerPreview = v.findViewById(R.id.btnServerPreview);
        MaterialButton btnDefaultSms = v.findViewById(R.id.btnSetDefaultSmsSettings);
        MaterialButton btnBattery = v.findViewById(R.id.btnBatteryUnrestricted);
        MaterialButton logout = v.findViewById(R.id.btnLogout);

        url.setText(GatewayPrefs.getBaseUrl(requireContext()));

        btnServerLive.setOnClickListener(x -> {
            try {
                GatewayPrefs.setBaseUrl(requireContext(), GatewayPrefs.SERVER_LIVE);
                url.setText(GatewayPrefs.SERVER_LIVE);
                GatewayPrefs.setMainTabsServerSynced(requireContext(), false);
                if (getActivity() instanceof MainActivity) getActivity().recreate();
            } catch (Exception e) {
                Toast.makeText(requireContext(), e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });

        btnServerPreview.setOnClickListener(x -> {
            try {
                GatewayPrefs.setBaseUrl(requireContext(), GatewayPrefs.SERVER_PREVIEW);
                url.setText(GatewayPrefs.SERVER_PREVIEW);
                GatewayPrefs.setMainTabsServerSynced(requireContext(), false);
                if (getActivity() instanceof MainActivity) getActivity().recreate();
            } catch (Exception e) {
                Toast.makeText(requireContext(), e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });

        btnBattery.setOnClickListener(x -> {
            try {
                if (BatteryHelper.isIgnoringBatteryOptimizations(requireContext())) {
                    Toast.makeText(requireContext(), R.string.battery_already_unrestricted,
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                BatteryHelper.openRequestIgnoreBatteryOptimizations(requireActivity());
            } catch (Exception e) {
                Toast.makeText(requireContext(), e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });

        btnDefaultSms.setOnClickListener(x -> {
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

        save.setOnClickListener(x -> {
            try {
                String u = String.valueOf(url.getText()).trim();
                if (u.isEmpty()) {
                    Toast.makeText(requireContext(), "URL required", Toast.LENGTH_SHORT).show();
                    return;
                }
                GatewayPrefs.setBaseUrl(requireContext(), u);
                GatewayPrefs.setMainTabsServerSynced(requireContext(), false);
                Toast.makeText(requireContext(), "Saved", Toast.LENGTH_SHORT).show();
                if (getActivity() instanceof MainActivity) {
                    getActivity().recreate();
                }
            } catch (Exception e) {
                Toast.makeText(requireContext(), e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });

        logout.setOnClickListener(x -> {
            try {
                SmsGatewayService.stop(requireContext().getApplicationContext());
                GatewayPrefs.logout(requireContext());
                startActivity(new Intent(requireContext(), LoginActivity.class));
                requireActivity().finish();
            } catch (Exception e) {
                Toast.makeText(requireContext(), e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
    }
}
