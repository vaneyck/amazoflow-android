package com.amazoflow.sample;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.method.ScrollingMovementMethod;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.amazoflow.sdk.Amazoflow;
import com.amazoflow.sdk.core.AmazoflowCore;
import com.amazoflow.sdk.core.AmazoflowRuntime;
import com.amazoflow.sdk.core.NotificationOpen;

import java.util.HashMap;
import java.util.Map;

/**
 * Exercises the SDK's public calls with plain buttons, and shows the installation id and the last notification
 * open. No extra dependencies.
 */
public final class MainActivity extends Activity {

    private TextView status;
    private String lastOpen = "none yet";

    private final AmazoflowCore.OpenListener openListener = new AmazoflowCore.OpenListener() {
        @Override
        public void onOpened(NotificationOpen open) {
            lastOpen = describe(open);
            refresh();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);

        status = new TextView(this);
        status.setMovementMethod(new ScrollingMovementMethod());
        root.addView(status, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(button("Identify", new Runnable() {
            @Override
            public void run() {
                Map<String, Object> traits = new HashMap<String, Object>();
                traits.put("plan", "free");
                Amazoflow.identify("sample-user-1", traits);
            }
        }));
        root.addView(button("Track event", new Runnable() {
            @Override
            public void run() {
                Map<String, Object> props = new HashMap<String, Object>();
                props.put("button", "track");
                Amazoflow.track("Sample Tapped", props);
            }
        }));
        root.addView(button("Set user properties", new Runnable() {
            @Override
            public void run() {
                Map<String, Object> props = new HashMap<String, Object>();
                props.put("favouriteColour", "teal");
                Amazoflow.setUserProperties(props);
            }
        }));
        root.addView(button("Screen view", new Runnable() {
            @Override
            public void run() {
                Amazoflow.screenView("/main");
            }
        }));
        root.addView(button("Flush", new Runnable() {
            @Override
            public void run() {
                Amazoflow.flush(new Runnable() {
                    @Override
                    public void run() {
                        status.post(new Runnable() {
                            @Override
                            public void run() {
                                refresh();
                            }
                        });
                    }
                });
            }
        }));

        setContentView(root);
        Amazoflow.notifications().addOnOpenedListener(openListener);
        // The launch open is delivered here: on a cold start the core has started before this listener exists.
        Amazoflow.notifications().getInitialOpen(open -> {
            if (open != null) {
                lastOpen = describe(open);
                refresh();
            }
        });
        refresh();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        Amazoflow.handleIntent(intent);
    }

    @Override
    protected void onDestroy() {
        Amazoflow.notifications().removeOnOpenedListener(openListener);
        super.onDestroy();
    }

    private static String describe(NotificationOpen open) {
        return "nid=" + open.nid + " type=" + open.type + " action=" + open.actionId + " deepLink=" + open.deepLink;
    }

    private void refresh() {
        status.setText("Installation id: " + Amazoflow.getInstallationId()
                + "\nLast notification open: " + lastOpen);
    }

    private Button button(String label, final Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
