package com.agrism.gateway;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;

public class LoginActivity extends AppCompatActivity {
    private static final int REQ_PERM = 3101;

    private TextInputEditText editServerUrl;
    private TextInputEditText editEmail;
    private TextInputEditText editPassword;
    private MaterialButton btnLogin;
    private boolean autoAttempted;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);

        editServerUrl = findViewById(R.id.editServerUrl);
        editEmail = findViewById(R.id.editEmail);
        editPassword = findViewById(R.id.editPassword);
        btnLogin = findViewById(R.id.btnLogin);

        findViewById(R.id.btnQuickAgriBooks).setOnClickListener(v ->
                editServerUrl.setText("https://agri-books.com"));
        findViewById(R.id.btnQuickPreview).setOnClickListener(v ->
                editServerUrl.setText("https://agri-sms-hub.preview.emergentagent.com"));

        editServerUrl.setText(GatewayPrefs.getServerUrl(this));
        editEmail.setText(GatewayPrefs.getEmail(this));
        editPassword.setText(GatewayPrefs.getPassword(this));

        btnLogin.setOnClickListener(v -> submitLogin(false));

        String existingToken = GatewayPrefs.getToken(this);
        if (!TextUtils.isEmpty(existingToken)) {
            ensureSmsPermissionsThen(() -> openMainAndStartGateway());
            return;
        }
        if (GatewayPrefs.hasCredentials(this) && !autoAttempted) {
            autoAttempted = true;
            ensureSmsPermissionsThen(() -> submitLogin(true));
        }
    }

    private void ensureSmsPermissionsThen(Runnable next) {
        try {
            java.util.ArrayList<String> need = new java.util.ArrayList<>();
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS)
                    != PackageManager.PERMISSION_GRANTED) {
                need.add(Manifest.permission.SEND_SMS);
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS)
                    != PackageManager.PERMISSION_GRANTED) {
                need.add(Manifest.permission.RECEIVE_SMS);
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS)
                    != PackageManager.PERMISSION_GRANTED) {
                need.add(Manifest.permission.READ_SMS);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    need.add(Manifest.permission.POST_NOTIFICATIONS);
                }
            }
            if (!need.isEmpty()) {
                pendingAfterPerm = next;
                ActivityCompat.requestPermissions(this,
                        need.toArray(new String[0]), REQ_PERM);
                return;
            }
            next.run();
        } catch (Exception e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private Runnable pendingAfterPerm;

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERM) {
            Runnable r = pendingAfterPerm;
            pendingAfterPerm = null;
            if (r != null) r.run();
        }
    }

    private void submitLogin(boolean silent) {
        try {
            String url = String.valueOf(editServerUrl.getText()).trim();
            String email = String.valueOf(editEmail.getText()).trim();
            String pass = String.valueOf(editPassword.getText());

            if (url.isEmpty() || email.isEmpty() || pass.isEmpty()) {
                if (!silent) Toast.makeText(this, "Fill all fields", Toast.LENGTH_SHORT).show();
                return;
            }
            GatewayPrefs.setServerUrl(this, url);
            if (!silent) btnLogin.setEnabled(false);
            SmsApiClient.login(this, url, email, pass, new SmsApiClient.LoginCallback() {
                @Override
                public void onSuccess(String token, @Nullable String orgId) {
                    runOnUiThread(() -> {
                        if (!silent) btnLogin.setEnabled(true);
                        GatewayPrefs.saveCredentials(LoginActivity.this, url, email, pass, token,
                                orgId != null ? orgId : "");
                        GatewayPrefs.setMainTabsServerSynced(LoginActivity.this, false);
                        ensureSmsPermissionsThen(() -> openMainAndStartGateway());
                    });
                }

                @Override
                public void onFailure(String message) {
                    runOnUiThread(() -> {
                        if (!silent) btnLogin.setEnabled(true);
                        if (!silent) {
                            Toast.makeText(LoginActivity.this, message, Toast.LENGTH_LONG).show();
                        }
                        SmsGatewayService.addLogLine("Login: " + message);
                    });
                }
            });
        } catch (Exception e) {
            if (!silent) btnLogin.setEnabled(true);
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void openMainAndStartGateway() {
        try {
            SmsGatewayService.start(getApplicationContext());
            startActivity(new Intent(this, MainActivity.class));
            finish();
        } catch (Exception e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }
}
