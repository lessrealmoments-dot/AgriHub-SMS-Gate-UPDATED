package com.agrism.gateway;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.os.Handler;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;

public class MainActivity extends AppCompatActivity {

    private final BroadcastReceiver mainTabsSyncedReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            recreate();
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (TextUtils.isEmpty(GatewayPrefs.getToken(this))) {
            startActivity(new Intent(this, LoginActivity.class));
            finish();
            return;
        }

        setContentView(R.layout.activity_main);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);

        TabLayout tabs = findViewById(R.id.tabLayout);
        ViewPager2 pager = findViewById(R.id.viewPager);
        boolean serverSynced = GatewayPrefs.isMainTabsServerSynced(this);
        MainPagerAdapter adapter = new MainPagerAdapter(this, serverSynced);
        pager.setAdapter(adapter);

        new TabLayoutMediator(tabs, pager,
                (tab, position) -> tab.setText(adapter.getTabTitleRes(position))).attach();

        try {
            if (!TextUtils.isEmpty(GatewayPrefs.getToken(this))) {
                SmsGatewayService.start(getApplicationContext());
            }
        } catch (Exception e) {
            SmsGatewayService.addLogLine("Main start service: " + e.getMessage());
        }

        maybeRequestBatteryOptimizationExemption();
    }

    private void maybeRequestBatteryOptimizationExemption() {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
            // Only prompt after the gateway is configured (token already loaded on this screen).
            if (TextUtils.isEmpty(GatewayPrefs.getToken(this))) return;
            if (GatewayPrefs.isBatteryOptPrompted(this)) return;
            if (BatteryHelper.isIgnoringBatteryOptimizations(this)) return;
            GatewayPrefs.setBatteryOptPrompted(this, true);
            new Handler().postDelayed(() -> {
                try {
                    BatteryHelper.openRequestIgnoreBatteryOptimizations(MainActivity.this);
                } catch (Exception ignored) {
                }
            }, 1500L);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter f = new IntentFilter(GatewayIntents.ACTION_MAIN_TABS_SYNCED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(mainTabsSyncedReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(mainTabsSyncedReceiver, f);
        }
    }

    @Override
    protected void onStop() {
        try {
            unregisterReceiver(mainTabsSyncedReceiver);
        } catch (Exception ignored) {
        }
        super.onStop();
    }
}
