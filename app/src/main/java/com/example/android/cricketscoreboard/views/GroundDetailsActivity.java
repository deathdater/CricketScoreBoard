package com.example.android.cricketscoreboard.views;

import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.android.cricketscoreboard.DatabaseHandler;
import com.example.android.cricketscoreboard.R;

/**
 * Registers cricket grounds and venues into local SQLite storage ({@code GROUND_DETAILS}).
 */
public class GroundDetailsActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ground_details);

        EditText groundNameInput = findViewById(R.id.groundName_edit_text);
        Spinner spinner = findViewById(R.id.city_spinner);
        Button saveBtn = findViewById(R.id.saveGround_btn);

        ArrayAdapter<CharSequence> adapter = ArrayAdapter.createFromResource(this,
                R.array.city_array, android.R.layout.simple_spinner_item);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);

        if (saveBtn != null) {
            saveBtn.setOnClickListener(v -> {
                String name = groundNameInput != null ? groundNameInput.getText().toString().trim() : "";
                if (name.isEmpty()) {
                    Toast.makeText(this, "Enter a ground name", Toast.LENGTH_SHORT).show();
                    return;
                }
                String city = spinner.getSelectedItem() != null ? spinner.getSelectedItem().toString() : "";
                DatabaseHandler db = new DatabaseHandler(this);
                db.addGround(name, city, 0f, 0f);
                Toast.makeText(this, "Ground saved: " + name, Toast.LENGTH_SHORT).show();
                if (groundNameInput != null) {
                    groundNameInput.setText("");
                }
            });
        }
    }
}
