package com.example.android.cricketscoreboard.views;

import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.Spinner;

import androidx.appcompat.app.AppCompatActivity;

import com.example.android.cricketscoreboard.DatabaseHandler;
import com.example.android.cricketscoreboard.R;

import java.util.ArrayList;

/**
 * Displays registered cricket grounds filtered by city from {@link DatabaseHandler}.
 */
public class ViewGrounds extends AppCompatActivity {

    private ListView groundListView;
    private DatabaseHandler dbHandler;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_view_grounds);

        dbHandler = new DatabaseHandler(this);
        groundListView = findViewById(R.id.ground_list);
        Spinner citySpinner = findViewById(R.id.groundCityNameSpinner);

        if (citySpinner != null) {
            citySpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                    String city = parent.getItemAtPosition(position) != null
                            ? parent.getItemAtPosition(position).toString() : null;
                    refreshGrounds(city);
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent) {
                    refreshGrounds(null);
                }
            });
        }
        refreshGrounds(null);
    }

    private void refreshGrounds(String city) {
        ArrayList<String> grounds = dbHandler.viewGroundsByCity(city);
        if (grounds.isEmpty()) {
            grounds = dbHandler.viewAllGrounds();
        }
        if (grounds.isEmpty()) {
            grounds.add("No grounds registered yet");
        }
        if (groundListView != null) {
            ArrayAdapter<String> adapter = new ArrayAdapter<>(
                    this, android.R.layout.simple_list_item_1, grounds);
            groundListView.setAdapter(adapter);
        }
    }
}
