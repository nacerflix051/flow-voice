package com.flowvoice.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private SharedPreferences sp;

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private TextView tv(String s, int size, String color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(Color.parseColor(color));
        if (bold) {
            t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        }
        t.setPadding(0, dp(14), 0, dp(4));
        return t;
    }

    private Button btn(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = getSharedPreferences("flow", MODE_PRIVATE);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.parseColor("#F5F4FF"));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(48), dp(20), dp(24));
        sv.addView(root);

        root.addView(tv("Flow Voice", 30, "#2B1F6E", true));
        root.addView(tv("Speak. Get clean text in any app.", 15, "#555570", false));

        root.addView(tv("1. Paste your free Gemini API key", 16, "#14141F", true));
        final EditText key = new EditText(this);
        key.setHint("Gemini API key");
        key.setSingleLine(true);
        key.setText(sp.getString("key", ""));
        root.addView(key);
        root.addView(btn("Save key", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sp.edit().putString("key", key.getText().toString().trim()).apply();
                Toast.makeText(MainActivity.this, "Saved", Toast.LENGTH_SHORT).show();
            }
        }));

        root.addView(tv("2. Allow the microphone", 16, "#14141F", true));
        root.addView(btn("Allow microphone", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            }
        }));

        root.addView(tv("3. Turn on the Flow Voice keyboard", 16, "#14141F", true));
        root.addView(btn("Open keyboard settings", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
            }
        }));

        root.addView(tv("4. Switch to Flow Voice", 16, "#14141F", true));
        root.addView(btn("Choose keyboard", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                imm.showInputMethodPicker();
            }
        }));

        root.addView(tv("5. Turn on the floating mic bubble", 16, "#14141F", true));
        root.addView(btn("Open accessibility settings", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            }
        }));

        root.addView(tv("Writing style", 16, "#14141F", true));
        Spinner sp2 = new Spinner(this);
        String[] names = {"Clean (default)", "Professional", "Casual", "Raw (exact words)"};
        ArrayAdapter<String> ad = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, names);
        sp2.setAdapter(ad);
        sp2.setSelection(sp.getInt("mode", 0));
        sp2.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                sp.edit().putInt("mode", position).apply();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        root.addView(sp2);

        root.addView(tv("Test here", 16, "#14141F", true));
        EditText test = new EditText(this);
        test.setHint("Tap here, switch to Flow Voice, press the mic and talk");
        test.setMinLines(4);
        test.setGravity(Gravity.TOP);
        test.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        root.addView(test);

        setContentView(sv);
    }
}
