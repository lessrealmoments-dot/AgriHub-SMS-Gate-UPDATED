package com.agrism.gateway;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

public class ComposeSmsActivity extends AppCompatActivity {
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            Intent i = getIntent();
            Uri uri = i != null ? i.getData() : null;
            String phone = extractPhone(uri);
            if (phone == null || phone.isEmpty()) {
                Toast.makeText(this, "No phone number", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            Intent conv = new Intent(this, ConversationActivity.class);
            conv.putExtra(ConversationActivity.EXTRA_PHONE, phone);
            String name = i.getStringExtra(Intent.EXTRA_TITLE);
            if (name != null) conv.putExtra(ConversationActivity.EXTRA_CUSTOMER_NAME, name);
            startActivity(conv);
        } catch (Exception e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
        } finally {
            finish();
        }
    }

    @Nullable
    private static String extractPhone(Uri uri) {
        if (uri == null) return null;
        String ssp = uri.getSchemeSpecificPart();
        if (ssp == null) return null;
        int q = ssp.indexOf('?');
        if (q >= 0) ssp = ssp.substring(0, q);
        return ssp;
    }
}
