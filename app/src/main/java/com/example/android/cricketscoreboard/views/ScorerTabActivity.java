package com.example.android.cricketscoreboard.views;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.example.android.cricketscoreboard.CricketAnimations;
import com.example.android.cricketscoreboard.DatabaseHandler;
import com.example.android.cricketscoreboard.R;
import com.example.android.cricketscoreboard.UiSettingsDialog;
import com.example.android.cricketscoreboard.ai.OfflineAiCommentaryEngine;
import com.example.android.cricketscoreboard.platform.PlatformModels.CommentaryEntry;
import com.example.android.cricketscoreboard.scoring.CricketAnalyticsCalculator;
import com.example.android.cricketscoreboard.scoring.CricketRulesProfile;
import com.example.android.cricketscoreboard.scoring.DeliveryEvent;
import com.example.android.cricketscoreboard.scoring.DeliveryEvent.DismissalType;
import com.example.android.cricketscoreboard.scoring.DeliveryEvent.ExtraType;
import com.example.android.cricketscoreboard.scoring.MatchState;
import com.example.android.cricketscoreboard.scoring.MatchState.InningsScorecard;
import com.example.android.cricketscoreboard.scoring.MatchState.MatchLifecycleStatus;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 4-Tab Live Match Center hosting:
 * <ul>
 *   <li>Tab 1: Responsive Quick Scorer Pad (with real club bowlers, dismissal picker, and Innings 2 transition)</li>
 *   <li>Tab 2: Live Batting, Bowling &amp; Fall-of-Wickets Scorecard</li>
 *   <li>Tab 3: Over-by-Over Manhattan &amp; Worm Analytics + Model Projections</li>
 *   <li>Tab 4: Match Summary, Rules Snapshot, Offline AI Commentary, Result Confirmation &amp; One-Tap Share</li>
 * </ul>
 *
 * <p>All 4 tabs stay synchronized in real time via {@link #refreshAllTabs()} after every delivery,
 * undo, innings transition, or result confirmation.
 */
public class ScorerTabActivity extends AppCompatActivity {

    private SectionsPagerAdapter mSectionsPagerAdapter;
    private ViewPager2 mViewPager;
    private Toolbar toolbar;
    private DatabaseHandler dbHandler;
    private String activeMatchUuid;
    private int activeBowlerId = 101;
    private String activeBowlerName = "Bowler 1";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_scorer_tab);

        toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("Match Center");
        }

        dbHandler = new DatabaseHandler(this);
        ensureActiveMatchUuid();
        updateToolbarSubtitle();

        mSectionsPagerAdapter = new SectionsPagerAdapter(this);
        mViewPager = findViewById(R.id.container);
        mViewPager.setAdapter(mSectionsPagerAdapter);
        mViewPager.setOffscreenPageLimit(3);

        TabLayout tabLayout = findViewById(R.id.tabs);
        new TabLayoutMediator(tabLayout, mViewPager,
                (tab, position) -> tab.setText(mSectionsPagerAdapter.getPageTitle(position)))
                .attach();

        FloatingActionButton fab = findViewById(R.id.fab);
        fab.setOnClickListener(view -> {
            MatchState current = getOrLoadMatchState();
            if (current == null || current.appliedEvents.isEmpty()) {
                Snackbar.make(view, "No delivery events to undo", Snackbar.LENGTH_SHORT).show();
            } else {
                dbHandler.undoLastMatchDelivery(current.matchUuid);
                refreshAllTabs();
                CricketAnimations.animateUndoRewind(mViewPager);
                Snackbar.make(view, "Last delivery undone", Snackbar.LENGTH_SHORT).show();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAllTabs();
    }

    private void ensureActiveMatchUuid() {
        if (getIntent() != null) {
            String fromIntent = getIntent().getStringExtra(ScorerPadActivity.EXTRA_MATCH_UUID);
            if (fromIntent != null && !fromIntent.isEmpty()) {
                activeMatchUuid = fromIntent;
            }
        }
        if (activeMatchUuid == null || activeMatchUuid.isEmpty()) {
            MatchState latest = dbHandler.getLatestActiveMatchState();
            if (latest != null) {
                activeMatchUuid = latest.matchUuid;
            } else {
                MatchState fresh = new MatchState(
                        UUID.randomUUID().toString(),
                        CricketRulesProfile.createStandardT20(),
                        1, "Home XI", 2, "Visitors XI",
                        MatchLifecycleStatus.PROVISIONAL);
                dbHandler.saveMatchSessionHeader(fresh, 0);
                activeMatchUuid = fresh.matchUuid;
            }
        }
    }

    public MatchState getOrLoadMatchState() {
        ensureActiveMatchUuid();
        MatchState loaded = dbHandler.loadMatchState(activeMatchUuid);
        if (loaded == null) {
            loaded = new MatchState(
                    activeMatchUuid,
                    CricketRulesProfile.createStandardT20(),
                    1, "Home XI", 2, "Visitors XI",
                    MatchLifecycleStatus.PROVISIONAL);
            dbHandler.saveMatchSessionHeader(loaded, 0);
        }
        return loaded;
    }

    public void startSecondInnings() {
        MatchState state = getOrLoadMatchState();
        if (state.currentInningsNumber >= 2) {
            Snackbar.make(mViewPager, "Innings 2 is already in progress.", Snackbar.LENGTH_SHORT).show();
            return;
        }
        InningsScorecard inn1 = state.getCurrentInnings();
        inn1.inningsClosed = true;
        inn1.closureReason = "INNINGS_BREAK";
        state.currentInningsNumber = 2;
        InningsScorecard inn2 = state.getOrCreateInnings(2);
        dbHandler.saveMatchSessionHeader(state, 0);
        refreshAllTabs();
        CricketAnimations.showCalloutBanner(this, "INNINGS 2 • CHASE ON", 0xFF12151A, 0xFFD4AF7A);
        Snackbar.make(mViewPager,
                "Innings 2 started • " + inn2.battingTeamName + " need " + inn2.targetRuns + " to win",
                Snackbar.LENGTH_LONG).show();
    }

    public void setActiveBowler(int id, String name) {
        this.activeBowlerId = id;
        this.activeBowlerName = name;
    }

    public int getActiveBowlerId() {
        return activeBowlerId;
    }

    public String getActiveBowlerName() {
        return activeBowlerName;
    }

    public DatabaseHandler getDbHandler() {
        return dbHandler;
    }

    public void updateToolbarSubtitle() {
        if (getSupportActionBar() == null) {
            return;
        }
        MatchState state = getOrLoadMatchState();
        getSupportActionBar().setSubtitle(
                state.teamAName + " vs " + state.teamBName + " • " + state.rulesProfile.profileName);
    }

    /**
     * Live-refreshes every attached Match Center tab fragment in place so Scorer Pad,
     * Scorecard, Match Charts, and Match Summary stay 100% synchronized.
     */
    public void refreshAllTabs() {
        updateToolbarSubtitle();
        for (Fragment fragment : getSupportFragmentManager().getFragments()) {
            if (fragment instanceof PlaceholderFragment && fragment.isAdded()) {
                ((PlaceholderFragment) fragment).refreshFromMatchState();
            }
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_scorer_tab, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_settings) {
            UiSettingsDialog.show(this);
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    public static class PlaceholderFragment extends Fragment {

        private static final String ARG_SECTION_NUMBER = "section_number";

        // Tab 1 (Scorer Pad) bound views
        private ProgressBar overProgress;
        private TextView oversField;
        private TextView fixtureTitleView;
        private TextView statusPillView;
        private TextView rateLineView;
        private Button startInnings2Btn;

        // Tabs 2–4 (Scorecard, Charts, Summary) bound views
        private TextView headerFixtureView;
        private TextView headerScoreView;
        private TextView headerMetaView;
        private TextView headerPillView;
        private TextView dynamicReportTextView;

        public PlaceholderFragment() {
        }

        public static PlaceholderFragment newInstance(int sectionNumber) {
            PlaceholderFragment fragment = new PlaceholderFragment();
            Bundle args = new Bundle();
            args.putInt(ARG_SECTION_NUMBER, sectionNumber);
            fragment.setArguments(args);
            return fragment;
        }

        @Override
        public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container,
                                 Bundle savedInstanceState) {
            int section = getArguments() != null ? getArguments().getInt(ARG_SECTION_NUMBER, 1) : 1;
            if (section == 1) {
                View rootView = inflater.inflate(R.layout.fragment_scorer_tab, container, false);
                bindScorerPadTab(rootView);
                return rootView;
            }
            return buildReportTabView(section);
        }

        @Override
        public void onResume() {
            super.onResume();
            refreshFromMatchState();
        }

        public void refreshFromMatchState() {
            if (!(getActivity() instanceof ScorerTabActivity)) {
                return;
            }
            int section = getArguments() != null ? getArguments().getInt(ARG_SECTION_NUMBER, 1) : 1;
            if (section == 1) {
                updateScorerPadHeader();
            } else {
                updateReportText(section);
            }
        }

        private void bindScorerPadTab(View rootView) {
            if (!(getActivity() instanceof ScorerTabActivity)) {
                return;
            }
            ScorerTabActivity host = (ScorerTabActivity) getActivity();

            overProgress = rootView.findViewById(R.id.status_CurrentOver);
            oversField = rootView.findViewById(R.id.oversBowled_field);
            fixtureTitleView = rootView.findViewById(R.id.match_center_fixture_title);
            statusPillView = rootView.findViewById(R.id.match_center_status_pill);
            rateLineView = rootView.findViewById(R.id.match_center_rate_line);
            startInnings2Btn = rootView.findViewById(R.id.btn_tab_start_innings_2);
            Button openFullScorerBtn = rootView.findViewById(R.id.btn_tab_open_full_scorer);

            Spinner bowlerSpinner = rootView.findViewById(R.id.bowlerName_spinner);
            RadioGroup runsGroup = rootView.findViewById(R.id.runsScored_radioGrp);
            Button nextBallBtn = rootView.findViewById(R.id.nxtBall_btn);
            Button wideBtn = rootView.findViewById(R.id.wideBowl_btn);
            Button noBallBtn = rootView.findViewById(R.id.noBowl_btn);
            Button byesBtn = rootView.findViewById(R.id.byes_btn);
            Button legByesBtn = rootView.findViewById(R.id.legByes_btn);
            Button outBtn = rootView.findViewById(R.id.out_btn);
            Button retdBtn = rootView.findViewById(R.id.retd_btn);

            // Populate real club players as bowlers (never city_array)
            List<String> bowlerChoices = new ArrayList<>();
            try {
                List<String> dbPlayers = host.getDbHandler().viewAllPlayers();
                if (dbPlayers != null) {
                    bowlerChoices.addAll(dbPlayers);
                }
            } catch (Exception ignored) {
            }
            if (bowlerChoices.isEmpty()) {
                bowlerChoices.addAll(Arrays.asList("Bowler 1", "Bowler 2", "Bowler 3", "Bowler 4"));
            }
            if (bowlerSpinner != null) {
                ArrayAdapter<String> bowlerAdapter = new ArrayAdapter<>(
                        requireContext(), android.R.layout.simple_spinner_item, bowlerChoices);
                bowlerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                bowlerSpinner.setAdapter(bowlerAdapter);
                bowlerSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                        String chosen = bowlerChoices.get(pos);
                        host.setActiveBowler(101 + pos, chosen);
                        updateScorerPadHeader();
                    }

                    @Override
                    public void onNothingSelected(AdapterView<?> parent) {
                    }
                });
            }

            if (startInnings2Btn != null) {
                startInnings2Btn.setOnClickListener(v -> host.startSecondInnings());
            }
            if (openFullScorerBtn != null) {
                openFullScorerBtn.setOnClickListener(v -> {
                    Intent intent = new Intent(requireContext(), ScorerPadActivity.class);
                    intent.putExtra(ScorerPadActivity.EXTRA_MATCH_UUID, host.getOrLoadMatchState().matchUuid);
                    startActivity(intent);
                });
            }

            View.OnClickListener recordHelper = v -> {
                int selectedRuns = getSelectedRuns(rootView, runsGroup);
                int vid = v.getId();
                if (vid == R.id.out_btn) {
                    showDismissalPickerDialog(rootView, selectedRuns);
                    return;
                }
                ExtraType extraType = ExtraType.NONE;
                int runsOffBat = selectedRuns;
                int extraRuns = 0;
                DismissalType dismissalType = DismissalType.NONE;

                if (vid == R.id.wideBowl_btn) {
                    extraType = ExtraType.WIDE;
                    runsOffBat = 0;
                    extraRuns = selectedRuns;
                } else if (vid == R.id.noBowl_btn) {
                    extraType = ExtraType.NO_BALL;
                } else if (vid == R.id.byes_btn) {
                    extraType = ExtraType.BYE;
                    runsOffBat = 0;
                    extraRuns = Math.max(1, selectedRuns);
                } else if (vid == R.id.legByes_btn) {
                    extraType = ExtraType.LEG_BYE;
                    runsOffBat = 0;
                    extraRuns = Math.max(1, selectedRuns);
                } else if (vid == R.id.retd_btn) {
                    dismissalType = DismissalType.RETIRED_HURT;
                }
                recordDelivery(rootView, runsOffBat, extraType, extraRuns, dismissalType);
            };

            if (nextBallBtn != null) nextBallBtn.setOnClickListener(recordHelper);
            if (wideBtn != null) wideBtn.setOnClickListener(recordHelper);
            if (noBallBtn != null) noBallBtn.setOnClickListener(recordHelper);
            if (byesBtn != null) byesBtn.setOnClickListener(recordHelper);
            if (legByesBtn != null) legByesBtn.setOnClickListener(recordHelper);
            if (outBtn != null) outBtn.setOnClickListener(recordHelper);
            if (retdBtn != null) retdBtn.setOnClickListener(recordHelper);

            updateScorerPadHeader();
        }

        private int getSelectedRuns(View rootView, RadioGroup runsGroup) {
            if (runsGroup == null) return 0;
            int checkedId = runsGroup.getCheckedRadioButtonId();
            RadioButton rb = rootView.findViewById(checkedId);
            if (rb != null && rb.getText() != null && rb.getText().length() > 0) {
                char c = rb.getText().charAt(0);
                if (c >= '0' && c <= '6') {
                    return c - '0';
                }
            }
            return 0;
        }

        private void showDismissalPickerDialog(View rootView, int runsOffBat) {
            final DismissalType[] types = new DismissalType[]{
                    DismissalType.BOWLED,
                    DismissalType.CAUGHT,
                    DismissalType.LBW,
                    DismissalType.RUN_OUT,
                    DismissalType.STUMPED,
                    DismissalType.HIT_WICKET
            };
            String[] labels = new String[]{"Bowled", "Caught", "LBW", "Run Out", "Stumped", "Hit Wicket"};
            new AlertDialog.Builder(requireContext())
                    .setTitle("Select Dismissal Type")
                    .setItems(labels, (d, which) ->
                            recordDelivery(rootView, which == 3 ? runsOffBat : 0, ExtraType.NONE, 0, types[which]))
                    .setNegativeButton("Cancel", null)
                    .show();
        }

        private void recordDelivery(View rootView, int runsOffBat, ExtraType extraType,
                                    int extraRuns, DismissalType dismissalType) {
            if (!(getActivity() instanceof ScorerTabActivity)) return;
            ScorerTabActivity host = (ScorerTabActivity) getActivity();
            MatchState current = host.getOrLoadMatchState();
            InningsScorecard curInn = current.getCurrentInnings();

            int bowlerId = host.getActiveBowlerId() > 0 ? host.getActiveBowlerId() : curInn.currentBowlerId;
            String bowlerName = host.getActiveBowlerName() != null && !host.getActiveBowlerName().isEmpty()
                    ? host.getActiveBowlerName() : curInn.currentBowlerName;

            DeliveryEvent ev = new DeliveryEvent.Builder()
                    .setMatchUuid(current.matchUuid)
                    .setInningsNumber(current.currentInningsNumber)
                    .setSequenceNumber(current.appliedEvents.size() + 1)
                    .setStriker(curInn.currentStrikerId, curInn.currentStrikerName)
                    .setNonStriker(curInn.currentNonStrikerId, curInn.currentNonStrikerName)
                    .setBowler(bowlerId, bowlerName)
                    .setRunsOffBat(runsOffBat)
                    .setExtraType(extraType)
                    .setExtraRuns(extraRuns)
                    .setDismissal(dismissalType, curInn.currentStrikerId, curInn.currentStrikerName, "", 0, "")
                    .setWasFreeHit(curInn.freeHitArmed)
                    .build();

            int oversBefore = curInn.completedOvers;
            try {
                MatchState updated = host.getDbHandler().recordMatchDelivery(current, ev);
                boolean overJustCompleted = updated.getCurrentInnings().completedOvers > oversBefore;
                host.refreshAllTabs();
                CricketAnimations.celebrateDelivery(host, oversField, ev, overJustCompleted);
            } catch (IllegalArgumentException ex) {
                Snackbar.make(rootView, ex.getMessage(), Snackbar.LENGTH_LONG).show();
            }
        }

        private void updateScorerPadHeader() {
            if (!(getActivity() instanceof ScorerTabActivity) || oversField == null) return;
            ScorerTabActivity host = (ScorerTabActivity) getActivity();
            MatchState state = host.getOrLoadMatchState();
            InningsScorecard inn = state.getCurrentInnings();

            if (overProgress != null) {
                overProgress.setMax(state.rulesProfile.ballsPerOver);
                CricketAnimations.animateOverProgress(overProgress, inn.ballsInCurrentOver);
            }
            oversField.setText(inn.battingTeamName + " " + inn.getScoreSlashWickets()
                    + " (" + inn.getOversNotation() + " Overs)");
            if (fixtureTitleView != null) {
                fixtureTitleView.setText(state.teamAName + " vs " + state.teamBName);
            }
            if (statusPillView != null) {
                String pill = inn.freeHitArmed
                        ? "FREE HIT"
                        : "INNINGS " + inn.inningsNumber + " • " + state.lifecycleStatus.name();
                statusPillView.setText(pill);
            }
            if (rateLineView != null) {
                String targetPart = inn.targetRuns > 0
                        ? String.format(Locale.US, " • Target %d (RRR %.2f)",
                        inn.targetRuns, inn.getRequiredRunRate(state.rulesProfile.maxOversPerInnings * state.rulesProfile.ballsPerOver))
                        : "";
                rateLineView.setText(String.format(Locale.US,
                        "CRR %.2f%s • %s* & %s • Bowl: %s",
                        inn.getCurrentRunRate(), targetPart,
                        inn.currentStrikerName, inn.currentNonStrikerName,
                        host.getActiveBowlerName()));
            }
            if (startInnings2Btn != null) {
                startInnings2Btn.setEnabled(state.currentInningsNumber == 1);
                startInnings2Btn.setText(state.currentInningsNumber == 1
                        ? "Start 2nd Innings" : "Innings 2 Active");
            }
        }

        private View buildReportTabView(int section) {
            ScrollView scrollView = new ScrollView(requireContext());
            scrollView.setFillViewport(true);
            scrollView.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.Color_Background));
            int pad = dp(18);
            scrollView.setPadding(pad, dp(16), pad, dp(88));

            LinearLayout container = new LinearLayout(requireContext());
            container.setOrientation(LinearLayout.VERTICAL);

            // Obsidian Live Summary Card at top of Tabs 2, 3, and 4
            LinearLayout heroCard = new LinearLayout(requireContext());
            heroCard.setOrientation(LinearLayout.VERTICAL);
            heroCard.setBackgroundResource(R.drawable.bg_hero_card);
            LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            heroLp.bottomMargin = dp(14);
            heroCard.setLayoutParams(heroLp);

            LinearLayout topRow = new LinearLayout(requireContext());
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            headerFixtureView = new TextView(requireContext());
            headerFixtureView.setTextColor(0xCCFFFFFF);
            headerFixtureView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            headerFixtureView.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            topRow.addView(headerFixtureView);

            headerPillView = new TextView(requireContext());
            headerPillView.setBackgroundResource(R.drawable.bg_pill_badge);
            headerPillView.setTextColor(0xFFD4AF7A);
            headerPillView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            headerPillView.setTypeface(null, Typeface.BOLD);
            headerPillView.setPadding(dp(10), dp(3), dp(10), dp(3));
            topRow.addView(headerPillView);
            heroCard.addView(topRow);

            headerScoreView = new TextView(requireContext());
            headerScoreView.setTextColor(0xFFFFFFFF);
            headerScoreView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
            headerScoreView.setTypeface(null, Typeface.BOLD);
            headerScoreView.setFontFeatureSettings("tnum");
            LinearLayout.LayoutParams scoreLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            scoreLp.topMargin = dp(8);
            headerScoreView.setLayoutParams(scoreLp);
            heroCard.addView(headerScoreView);

            headerMetaView = new TextView(requireContext());
            headerMetaView.setTextColor(0xB3FFFFFF);
            headerMetaView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            metaLp.topMargin = dp(4);
            headerMetaView.setLayoutParams(metaLp);
            heroCard.addView(headerMetaView);

            container.addView(heroCard);

            // Action Buttons Row
            LinearLayout actionRow = new LinearLayout(requireContext());
            actionRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams actionLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            actionLp.bottomMargin = dp(14);
            actionRow.setLayoutParams(actionLp);

            actionRow.addView(createStyledActionButton("Share Score", false, v -> {
                if (getActivity() instanceof ScorerTabActivity) {
                    ScorerTabActivity host = (ScorerTabActivity) getActivity();
                    MatchState state = host.getOrLoadMatchState();
                    Intent sendIntent = new Intent(Intent.ACTION_SEND);
                    sendIntent.setType("text/plain");
                    sendIntent.putExtra(Intent.EXTRA_TEXT,
                            CricketAnalyticsCalculator.buildShareableScorecardText(state));
                    startActivity(Intent.createChooser(sendIntent, "Share Live Cricket Scorecard"));
                }
            }));

            if (section == 4) {
                actionRow.addView(createStyledActionButton("Generate AI Comm", false, v -> {
                    if (getActivity() instanceof ScorerTabActivity) {
                        ScorerTabActivity host = (ScorerTabActivity) getActivity();
                        MatchState current = host.getOrLoadMatchState();
                        OfflineAiCommentaryEngine aiEngine = new OfflineAiCommentaryEngine();
                        List<CommentaryEntry> entries = aiEngine.generateBatchForQueuedEvents(
                                "club_local", current, current.appliedEvents);
                        for (CommentaryEntry entry : entries) {
                            host.getDbHandler().saveCommentaryEntry(entry);
                        }
                        host.refreshAllTabs();
                        Snackbar.make(scrollView,
                                "Generated " + entries.size() + " offline AI commentary lines",
                                Snackbar.LENGTH_SHORT).show();
                    }
                }));

                actionRow.addView(createStyledActionButton("Confirm Result", true, v -> {
                    if (getActivity() instanceof ScorerTabActivity) {
                        ScorerTabActivity host = (ScorerTabActivity) getActivity();
                        MatchState current = host.getOrLoadMatchState();
                        host.getDbHandler().confirmAndCommitMatchStats(current.matchUuid, false);
                        host.refreshAllTabs();
                        CricketAnimations.showCalloutBanner(host, "OFFICIAL RESULT CONFIRMED", 0xFF1E7E34, 0xFFFFFFFF);
                        Snackbar.make(scrollView, "Match Confirmed & Career Stats Updated",
                                Snackbar.LENGTH_SHORT).show();
                    }
                }));
            } else {
                actionRow.addView(createStyledActionButton("Open Full Scorer", true, v -> {
                    if (getActivity() instanceof ScorerTabActivity) {
                        ScorerTabActivity host = (ScorerTabActivity) getActivity();
                        Intent intent = new Intent(requireContext(), ScorerPadActivity.class);
                        intent.putExtra(ScorerPadActivity.EXTRA_MATCH_UUID, host.getOrLoadMatchState().matchUuid);
                        startActivity(intent);
                    }
                }));
            }

            container.addView(actionRow);

            // Grouped Surface Report Card
            LinearLayout reportCard = new LinearLayout(requireContext());
            reportCard.setOrientation(LinearLayout.VERTICAL);
            reportCard.setBackgroundResource(R.drawable.bg_grouped_surface);
            reportCard.setPadding(dp(16), dp(16), dp(16), dp(16));

            dynamicReportTextView = new TextView(requireContext());
            dynamicReportTextView.setTypeface(Typeface.MONOSPACE);
            dynamicReportTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            dynamicReportTextView.setTextColor(ContextCompat.getColor(requireContext(), R.color.colorTextPrimary));
            dynamicReportTextView.setLineSpacing(dp(3), 1f);
            reportCard.addView(dynamicReportTextView);

            container.addView(reportCard);
            scrollView.addView(container);
            updateReportText(section);
            return scrollView;
        }

        private Button createStyledActionButton(String label, boolean primary, View.OnClickListener listener) {
            Button btn = new Button(requireContext());
            btn.setText(label);
            btn.setAllCaps(false);
            btn.setTextSize(12.5f);
            btn.setStateListAnimator(null);
            btn.setMinHeight(dp(44));
            btn.setMinimumHeight(dp(44));
            btn.setPadding(dp(10), dp(6), dp(10), dp(6));
            if (primary) {
                btn.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.colorPrimary));
                btn.setTextColor(ContextCompat.getColor(requireContext(), R.color.colorOnPrimary));
            } else {
                btn.setBackgroundResource(R.drawable.bg_grouped_surface);
                btn.setTextColor(ContextCompat.getColor(requireContext(), R.color.colorTextPrimary));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(3), 0, dp(3), 0);
            btn.setLayoutParams(lp);
            btn.setOnClickListener(listener);
            return btn;
        }

        private void updateReportText(int section) {
            if (!(getActivity() instanceof ScorerTabActivity) || dynamicReportTextView == null) {
                return;
            }
            ScorerTabActivity host = (ScorerTabActivity) getActivity();
            MatchState state = host.getOrLoadMatchState();
            InningsScorecard inn = state.getCurrentInnings();

            if (headerFixtureView != null) {
                headerFixtureView.setText(state.teamAName + " vs " + state.teamBName);
            }
            if (headerPillView != null) {
                headerPillView.setText(state.lifecycleStatus.name());
            }
            if (headerScoreView != null) {
                headerScoreView.setText(inn.battingTeamName + " " + inn.getScoreSlashWickets()
                        + " (" + inn.getOversNotation() + " ov)");
            }
            if (headerMetaView != null) {
                String chasePart = inn.targetRuns > 0
                        ? String.format(Locale.US, " • Target %d (RRR %.2f)",
                        inn.targetRuns, inn.getRequiredRunRate(state.rulesProfile.maxOversPerInnings * state.rulesProfile.ballsPerOver))
                        : "";
                headerMetaView.setText(String.format(Locale.US, "Innings %d • CRR %.2f%s • %s",
                        inn.inningsNumber, inn.getCurrentRunRate(), chasePart, state.rulesProfile.profileName));
            }

            if (section == 2) {
                dynamicReportTextView.setText(CricketAnalyticsCalculator.buildFullScorecardReport(state));
            } else if (section == 3) {
                dynamicReportTextView.setText(CricketAnalyticsCalculator.buildOverByOverChartReport(state));
            } else {
                StringBuilder sb = new StringBuilder();
                sb.append(CricketAnalyticsCalculator.buildShareableScorecardText(state)).append("\n\n");
                sb.append("ACTIVE RULES SNAPSHOT (").append(state.rulesProfile.profileId)
                        .append(" v").append(state.rulesProfile.version).append("):\n");
                List<String> rulesNotes = state.rulesProfile.describeActiveRules();
                for (String note : rulesNotes) {
                    sb.append("  • ").append(note).append("\n");
                }
                sb.append("\nRECENT BALL-BY-BALL COMMENTARY:\n");
                List<CommentaryEntry> savedAi = host.getDbHandler().getCommentaryForMatch(state.matchUuid);
                if (!savedAi.isEmpty()) {
                    sb.append("  [Offline AI & Moderated Commentary]\n");
                    int count = Math.min(10, savedAi.size());
                    for (int i = 0; i < count; i++) {
                        CommentaryEntry ce = savedAi.get(i);
                        sb.append("  [").append(ce.source).append("] ")
                                .append(ce.overBallLabel).append(" ").append(ce.text).append("\n");
                    }
                    sb.append("\n");
                }
                if (inn.commentaryLog.isEmpty()) {
                    sb.append("  No balls bowled yet in Innings ").append(inn.inningsNumber).append(".\n");
                } else {
                    int start = Math.max(0, inn.commentaryLog.size() - 15);
                    for (int i = inn.commentaryLog.size() - 1; i >= start; i--) {
                        sb.append("  ").append(inn.commentaryLog.get(i)).append("\n");
                    }
                }
                dynamicReportTextView.setText(sb.toString());
            }
        }

        private int dp(int value) {
            return Math.round(value * getResources().getDisplayMetrics().density);
        }
    }

    public static class SectionsPagerAdapter extends FragmentStateAdapter {

        public SectionsPagerAdapter(@NonNull FragmentActivity activity) {
            super(activity);
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            return PlaceholderFragment.newInstance(position + 1);
        }

        @Override
        public int getItemCount() {
            return 4;
        }

        public CharSequence getPageTitle(int position) {
            switch (position) {
                case 0:
                    return "Scorer Pad";
                case 1:
                    return "Scorecard";
                case 2:
                    return "Match Charts";
                case 3:
                    return "Match Summary";
            }
            return null;
        }
    }
}
