package org.smbclient.app;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Stack;
import java.util.concurrent.ConcurrentHashMap;

public class MainActivity extends AppCompatActivity {

    private static final int PERMISSION_REQUEST_CODE = 100;
    private static final int SWIPE_THRESHOLD = 100;
    private static final int SWIPE_VELOCITY_THRESHOLD = 100;
    private static final int REQUEST_CODE_UPLOAD_FILE = 200;
    private static final int REQUEST_CODE_SELECT_DOWNLOAD_DIR = 201;
    
    private Python py;
    private PyObject connectionManager;
    private PyObject fileBrowser;
    
    private String pendingDownloadFilename = null;
    private String pendingDownloadTransferKey = null;
    
    private LinearLayout mainLayout;
    private TextView tvStatus;
    private TextView tvPath;
    private TextView tvClipboard;
    private TextView tvTransferProgress;
    private ProgressBar progressBar;
    private ProgressBar progressBarTransfer;
    private LinearLayout layoutConnect;
    private LinearLayout layoutBrowser;
    private LinearLayout layoutShares;
    private LinearLayout layoutTransfer;
    private ListView lvFiles;
    private EditText etServerIp;
    private EditText etPort;
    private EditText etUsername;
    private EditText etPassword;
    private EditText etShareName;
    private Spinner spinnerConnections;
    private Button btnPaste;
    private Button btnBack;
    private Button btnForward;
    private Button btnHome;
    private Button btnUpload;
    private Button btnCancelTransfer;
    
    private List<Map<String, Object>> fileDataList = new ArrayList<>();
    private FileListAdapter fileAdapter;
    private Handler mainHandler = new Handler(Looper.getMainLooper());
    private JSONObject savedConnections;
    
    private GestureDetector gestureDetector;
    private Stack<String> backStack = new Stack<>();
    private Stack<String> forwardStack = new Stack<>();
    private String currentPath = "/";
    private boolean isViewingShares = false;
    private List<String> availableShares = new ArrayList<>();
    
    private boolean isTransferring = false;
    private volatile boolean cancelTransfer = false;
    private volatile boolean transferProgressRunning = false;
    private Thread transferProgressThread;
    private Map<String, TransferInfo> transferRecords = new ConcurrentHashMap<>();
    private static final String TRANSFER_RECORDS_FILE = "transfer_records.dat";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        
        CryptoHelper.init();
        
        if (!Python.isStarted()) {
            Python.start(new AndroidPlatform(this));
        }
        py = Python.getInstance();
        
        initPythonModules();
        loadTransferRecords();
        checkPermissions();
        setupUI();
        setupGestureDetector();
    }
    
    private void initPythonModules() {
        try {
            PyObject connectionModule = py.getModule("connection");
            connectionManager = connectionModule.callAttr("SMBConnectionManager");
            
            PyObject fileBrowserModule = py.getModule("file_browser");
            fileBrowser = fileBrowserModule.callAttr("FileBrowser");
            fileBrowser.callAttr("set_connection", connectionManager);
        } catch (Exception e) {
            String errorDetail = e.getMessage();
            if (e.getCause() != null) {
                errorDetail += "\n原因: " + e.getCause().getMessage();
            }
            showError("Python模块初始化失败:\n" + errorDetail);
        }
    }
    
    private void checkPermissions() {
        List<String> permissions = new ArrayList<>();

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.INTERNET)
                != PackageManager.PERMISSION_GRANTED) {
            permissions.add(Manifest.permission.INTERNET);
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_NETWORK_STATE)
                != PackageManager.PERMISSION_GRANTED) {
            permissions.add(Manifest.permission.ACCESS_NETWORK_STATE);
        }

        // 文件读写全部通过 SAF（ACTION_OPEN_DOCUMENT_TREE / ACTION_GET_CONTENT）或
        // 应用私有目录完成，因此不再申请任何存储权限。
        if (!permissions.isEmpty()) {
            ActivityCompat.requestPermissions(this,
                    permissions.toArray(new String[0]), PERMISSION_REQUEST_CODE);
        }
    }

    private void setupGestureDetector() {
        gestureDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                if (e1 == null || e2 == null) return false;
                
                float diffX = e2.getX() - e1.getX();
                float diffY = e2.getY() - e1.getY();
                
                if (Math.abs(diffX) > Math.abs(diffY)) {
                    if (Math.abs(diffX) > SWIPE_THRESHOLD && Math.abs(velocityX) > SWIPE_VELOCITY_THRESHOLD) {
                        if (diffX > 0) {
                            onSwipeRight();
                        } else {
                            onSwipeLeft();
                        }
                        return true;
                    }
                }
                return false;
            }
        });
    }
    
    private void onSwipeRight() {
        if (layoutBrowser.getVisibility() == View.VISIBLE) {
            goBack();
        }
    }
    
    private void onSwipeLeft() {
        if (layoutBrowser.getVisibility() == View.VISIBLE) {
            goForward();
        }
    }
    
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        gestureDetector.onTouchEvent(ev);
        return super.dispatchTouchEvent(ev);
    }
    
    private void setupUI() {
        mainLayout = new LinearLayout(this);
        mainLayout.setOrientation(LinearLayout.VERTICAL);
        mainLayout.setBackgroundColor(ContextCompat.getColor(this, R.color.background));
        mainLayout.setPadding(dpToPx(12), dpToPx(12), dpToPx(12), dpToPx(12));
        
        tvStatus = new TextView(this);
        tvStatus.setText("未连接");
        tvStatus.setTextSize(14);
        tvStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        tvStatus.setPadding(0, 0, 0, dpToPx(12));
        mainLayout.addView(tvStatus);
        
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setVisibility(View.GONE);
        mainLayout.addView(progressBar);
        
        layoutConnect = createCardLayout();
        
        TextView tvConnectTitle = createTitleText("连接服务器");
        layoutConnect.addView(tvConnectTitle);
        
        TextView tvServerIpLabel = createLabelText("服务器IP");
        layoutConnect.addView(tvServerIpLabel);
        etServerIp = createEditText("例如: 192.168.1.100");
        layoutConnect.addView(etServerIp);
        
        TextView tvPortLabel = createLabelText("端口");
        layoutConnect.addView(tvPortLabel);
        etPort = createEditText("默认445");
        etPort.setText("445");
        layoutConnect.addView(etPort);
        
        TextView tvUsernameLabel = createLabelText("用户名");
        layoutConnect.addView(tvUsernameLabel);
        etUsername = createEditText("输入用户名");
        layoutConnect.addView(etUsername);
        
        TextView tvPasswordLabel = createLabelText("密码");
        layoutConnect.addView(tvPasswordLabel);
        etPassword = createEditText("输入密码");
        etPassword.setInputType(android.text.InputType.TYPE_CLASS_TEXT | 
            android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        layoutConnect.addView(etPassword);
        
        TextView tvShareLabel = createLabelText("共享名称 (可选)");
        layoutConnect.addView(tvShareLabel);
        etShareName = createEditText("留空则自动列出");
        layoutConnect.addView(etShareName);
        
        LinearLayout btnLayout = new LinearLayout(this);
        btnLayout.setOrientation(LinearLayout.HORIZONTAL);
        btnLayout.setPadding(0, dpToPx(12), 0, 0);
        
        Button btnConnect = createPrimaryButton("连接");
        btnConnect.setOnClickListener(v -> connect());
        btnLayout.addView(btnConnect, createButtonParams(1));
        
        Button btnDiagnose = createButton("诊断");
        btnDiagnose.setOnClickListener(v -> runNetworkDiagnostics());
        btnLayout.addView(btnDiagnose, createButtonParams(1));
        
        Button btnSaveConn = createButton("保存");
        btnSaveConn.setOnClickListener(v -> saveConnection());
        btnLayout.addView(btnSaveConn, createButtonParams(1));
        
        layoutConnect.addView(btnLayout);
        
        LinearLayout btnLayout2 = new LinearLayout(this);
        btnLayout2.setOrientation(LinearLayout.HORIZONTAL);
        
        Button btnLoadConn = createButton("加载");
        btnLoadConn.setOnClickListener(v -> loadConnections());
        btnLayout2.addView(btnLoadConn, createButtonParams(1));
        
        Button btnDeleteConn = createButton("删除");
        btnDeleteConn.setOnClickListener(v -> deleteConnection());
        btnLayout2.addView(btnDeleteConn, createButtonParams(1));
        
        layoutConnect.addView(btnLayout2);
        
        TextView tvSavedLabel = createLabelText("已保存的连接");
        layoutConnect.addView(tvSavedLabel);
        
        spinnerConnections = new Spinner(this);
        layoutConnect.addView(spinnerConnections);
        
        mainLayout.addView(layoutConnect);
        
        layoutBrowser = createCardLayout();
        layoutBrowser.setVisibility(View.GONE);
        
        TextView tvPathLabel = createLabelText("当前路径");
        layoutBrowser.addView(tvPathLabel);
        
        tvPath = new TextView(this);
        tvPath.setText("/");
        tvPath.setTextSize(16);
        tvPath.setTextColor(ContextCompat.getColor(this, R.color.primary));
        tvPath.setTypeface(null, Typeface.BOLD);
        tvPath.setPadding(0, 0, 0, dpToPx(8));
        layoutBrowser.addView(tvPath);
        
        LinearLayout navBtnLayout = new LinearLayout(this);
        navBtnLayout.setOrientation(LinearLayout.HORIZONTAL);
        
        btnBack = createButton("◀ 后退");
        btnBack.setOnClickListener(v -> goBack());
        btnBack.setEnabled(false);
        navBtnLayout.addView(btnBack, createButtonParams(1));
        
        btnForward = createButton("前进 ▶");
        btnForward.setOnClickListener(v -> goForward());
        btnForward.setEnabled(false);
        navBtnLayout.addView(btnForward, createButtonParams(1));
        
        btnHome = createPrimaryButton("主页");
        btnHome.setOnClickListener(v -> goHome());
        navBtnLayout.addView(btnHome, createButtonParams(1));
        
        layoutBrowser.addView(navBtnLayout);
        
        LinearLayout actionBtnLayout = new LinearLayout(this);
        actionBtnLayout.setOrientation(LinearLayout.HORIZONTAL);
        
        Button btnUp = createButton("上级");
        btnUp.setOnClickListener(v -> navigateUp());
        actionBtnLayout.addView(btnUp, createButtonParams(1));
        
        Button btnRefresh = createButton("刷新");
        btnRefresh.setOnClickListener(v -> refreshFileList());
        actionBtnLayout.addView(btnRefresh, createButtonParams(1));
        
        Button btnNewDir = createButton("新建");
        btnNewDir.setOnClickListener(v -> showCreateDirectoryDialog());
        actionBtnLayout.addView(btnNewDir, createButtonParams(1));
        
        layoutBrowser.addView(actionBtnLayout);
        
        LinearLayout actionBtnLayout2 = new LinearLayout(this);
        actionBtnLayout2.setOrientation(LinearLayout.HORIZONTAL);
        
        btnUpload = createAccentButton("上传");
        btnUpload.setOnClickListener(v -> selectFileToUpload());
        actionBtnLayout2.addView(btnUpload, createButtonParams(1));
        
        btnPaste = createButton("粘贴");
        btnPaste.setOnClickListener(v -> pasteFromClipboard());
        btnPaste.setEnabled(false);
        actionBtnLayout2.addView(btnPaste, createButtonParams(1));
        
        Button btnDisconnect = createButton("断开");
        btnDisconnect.setOnClickListener(v -> disconnect());
        actionBtnLayout2.addView(btnDisconnect, createButtonParams(1));
        
        layoutBrowser.addView(actionBtnLayout2);
        
        tvClipboard = new TextView(this);
        tvClipboard.setTextSize(12);
        tvClipboard.setTextColor(ContextCompat.getColor(this, R.color.accent));
        tvClipboard.setPadding(0, dpToPx(8), 0, dpToPx(4));
        tvClipboard.setVisibility(View.GONE);
        layoutBrowser.addView(tvClipboard);
        
        layoutTransfer = new LinearLayout(this);
        layoutTransfer.setOrientation(LinearLayout.VERTICAL);
        layoutTransfer.setVisibility(View.GONE);
        layoutTransfer.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_card));
        layoutTransfer.setPadding(dpToPx(12), dpToPx(12), dpToPx(12), dpToPx(12));
        
        tvTransferProgress = new TextView(this);
        tvTransferProgress.setText("准备中...");
        tvTransferProgress.setTextSize(12);
        tvTransferProgress.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        layoutTransfer.addView(tvTransferProgress);
        
        progressBarTransfer = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBarTransfer.setMax(100);
        progressBarTransfer.setProgress(0);
        layoutTransfer.addView(progressBarTransfer);
        
        btnCancelTransfer = createButton("取消");
        btnCancelTransfer.setOnClickListener(v -> cancelCurrentTransfer());
        layoutTransfer.addView(btnCancelTransfer);
        
        layoutBrowser.addView(layoutTransfer);
        
        TextView tvFilesLabel = createLabelText("文件列表");
        layoutBrowser.addView(tvFilesLabel);
        
        lvFiles = new ListView(this);
        fileAdapter = new FileListAdapter(this, fileDataList);
        lvFiles.setAdapter(fileAdapter);
        lvFiles.setOnItemClickListener((parent, view, position, id) -> {
            onFileClick(position);
        });
        lvFiles.setOnItemLongClickListener((parent, view, position, id) -> {
            showFileOperationDialog(position);
            return true;
        });
        
        LinearLayout.LayoutParams lvParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 
            LinearLayout.LayoutParams.MATCH_PARENT, 
            1.0f);
        layoutBrowser.addView(lvFiles, lvParams);
        
        mainLayout.addView(layoutBrowser);
        
        layoutShares = createCardLayout();
        layoutShares.setVisibility(View.GONE);
        
        TextView tvSharesTitle = createTitleText("可用共享列表");
        layoutShares.addView(tvSharesTitle);
        
        ListView lvShares = new ListView(this);
        ArrayAdapter<String> sharesAdapter = new ArrayAdapter<>(this,
            android.R.layout.simple_list_item_1, availableShares);
        lvShares.setAdapter(sharesAdapter);
        lvShares.setOnItemClickListener((parent, view, position, id) -> {
            String shareName = availableShares.get(position);
            selectShare(shareName);
        });
        
        LinearLayout.LayoutParams sharesLvParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT,
            1.0f);
        layoutShares.addView(lvShares, sharesLvParams);
        
        Button btnSharesDisconnect = createButton("断开连接");
        btnSharesDisconnect.setOnClickListener(v -> disconnect());
        layoutShares.addView(btnSharesDisconnect);
        
        mainLayout.addView(layoutShares);
        
        setContentView(mainLayout);
    }
    
    private LinearLayout.LayoutParams createButtonParams(float weight) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            weight
        );
        params.setMargins(dpToPx(2), 0, dpToPx(2), 0);
        return params;
    }
    
    private EditText createEditText(String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setTextSize(14);
        et.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        et.setHintTextColor(ContextCompat.getColor(this, R.color.text_hint));
        et.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_edittext));
        et.setPadding(dpToPx(12), dpToPx(12), dpToPx(12), dpToPx(12));
        et.setMinHeight(dpToPx(48));
        return et;
    }
    
    private Button createButton(String text) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextSize(13);
        btn.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        btn.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_button_secondary));
        btn.setPadding(dpToPx(12), dpToPx(4), dpToPx(12), dpToPx(4));
        btn.setMinHeight(0);
        btn.setMinimumHeight(0);
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        return btn;
    }
    
    private Button createPrimaryButton(String text) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextSize(13);
        btn.setTextColor(Color.WHITE);
        btn.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_button_primary));
        btn.setPadding(dpToPx(14), dpToPx(4), dpToPx(14), dpToPx(4));
        btn.setMinHeight(0);
        btn.setMinimumHeight(0);
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        return btn;
    }
    
    private Button createAccentButton(String text) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextSize(13);
        btn.setTextColor(Color.WHITE);
        btn.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_button_accent));
        btn.setPadding(dpToPx(14), dpToPx(4), dpToPx(14), dpToPx(4));
        btn.setMinHeight(0);
        btn.setMinimumHeight(0);
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        return btn;
    }
    
    private LinearLayout createCardLayout() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_card));
        card.setPadding(dpToPx(16), dpToPx(16), dpToPx(16), dpToPx(16));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        );
        params.setMargins(0, 0, 0, dpToPx(12));
        card.setLayoutParams(params);
        return card;
    }
    
    private TextView createTitleText(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(18);
        tv.setTextColor(ContextCompat.getColor(this, R.color.primary));
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, 0, 0, dpToPx(12));
        return tv;
    }
    
    private TextView createLabelText(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        tv.setPadding(0, dpToPx(4), 0, dpToPx(4));
        return tv;
    }
    
    private int dpToPx(int dp) {
        return (int) (dp * getResources().getDisplayMetrics().density);
    }
    
    private void runNetworkDiagnostics() {
        final String serverIp = etServerIp.getText().toString().trim();
        final String portStr = etPort.getText().toString().trim();
        
        if (serverIp.isEmpty()) {
            showError("请输入服务器IP地址");
            return;
        }
        
        final int port = parsePort(portStr, 445);
        
        showProgress(true);
        tvStatus.setText("正在运行网络诊断...");
        
        new Thread(() -> {
            try {
                String diagnosticsJson = connectionManager.callAttr("run_network_diagnostics", 
                    serverIp, port).toString();
                
                mainHandler.post(() -> {
                    showProgress(false);
                    showDiagnosticsResult(diagnosticsJson);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    showProgress(false);
                    showError("诊断失败: " + e.getMessage());
                });
            }
        }).start();
    }
    
    private int parsePort(String portStr, int defaultPort) {
        if (portStr == null || portStr.isEmpty()) {
            return defaultPort;
        }
        try {
            return Integer.parseInt(portStr);
        } catch (NumberFormatException e) {
            return defaultPort;
        }
    }
    
    private void showDiagnosticsResult(String diagnosticsJson) {
        try {
            JSONObject result = new JSONObject(diagnosticsJson);
            StringBuilder message = new StringBuilder();
            
            JSONObject localInfo = result.optJSONObject("local_info");
            if (localInfo != null) {
                message.append("=== 本地网络信息 ===\n");
                message.append("主机名: ").append(localInfo.optString("hostname", "未知")).append("\n");
                message.append("本地IP: ").append(localInfo.optString("local_ip", "未知")).append("\n");
                message.append("本地网段: ").append(localInfo.optString("subnet", "未知")).append("\n\n");
            }
            
            JSONObject subnetCheck = result.optJSONObject("subnet_check");
            if (subnetCheck != null) {
                message.append("=== 网段检测 ===\n");
                message.append(subnetCheck.optString("message", "")).append("\n");
                if (subnetCheck.optBoolean("cross_subnet", false)) {
                    message.append("本地网段: ").append(subnetCheck.optString("local_subnet", "")).append("\n");
                    message.append("目标网段: ").append(subnetCheck.optString("target_subnet", "")).append("\n\n");
                } else {
                    message.append("\n");
                }
            }
            
            JSONObject hostReachable = result.optJSONObject("host_reachable");
            if (hostReachable != null) {
                message.append("=== 主机可达性 ===\n");
                message.append(hostReachable.optString("message", "")).append("\n\n");
            }
            
            JSONObject portCheck = result.optJSONObject("port_check");
            if (portCheck != null) {
                message.append("=== 端口检测 ===\n");
                message.append(portCheck.optString("message", "")).append("\n\n");
            }
            
            JSONArray recommendations = result.optJSONArray("recommendations");
            if (recommendations != null && recommendations.length() > 0) {
                message.append("=== 诊断建议 ===\n");
                for (int i = 0; i < recommendations.length(); i++) {
                    message.append(recommendations.getString(i)).append("\n");
                }
            }
            
            new AlertDialog.Builder(this)
                .setTitle("网络诊断结果")
                .setMessage(message.toString())
                .setPositiveButton("确定", null)
                .setNeutralButton("复制", (d, w) -> {
                    android.content.ClipboardManager clipboard = 
                        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    android.content.ClipData clip = android.content.ClipData.newPlainText(
                        "诊断结果", message.toString());
                    clipboard.setPrimaryClip(clip);
                    Toast.makeText(this, "已复制到剪贴板", Toast.LENGTH_SHORT).show();
                })
                .show();
                
        } catch (Exception e) {
            showError("解析诊断结果失败: " + e.getMessage());
        }
    }
    
    private void connect() {
        String serverIp = etServerIp.getText().toString().trim();
        String port = etPort.getText().toString().trim();
        String username = etUsername.getText().toString().trim();
        String password = etPassword.getText().toString().trim();
        String shareName = etShareName.getText().toString().trim();
        
        if (serverIp.isEmpty()) {
            showError("请输入服务器IP");
            return;
        }
        
        showProgress(true);
        tvStatus.setText("正在连接...");
        
        new Thread(() -> {
            try {
                String resultJson = connectionManager.callAttr("connect",
                    serverIp, port, username, password, shareName).toString();
                JSONArray resultArray = new JSONArray(resultJson);
                
                boolean success = resultArray.getBoolean(0);
                String message = resultArray.getString(1);
                
                mainHandler.post(() -> {
                    showProgress(false);
                    tvStatus.setText(message);
                    
                    if (success) {
                        layoutConnect.setVisibility(View.GONE);
                        
                        if (shareName.isEmpty()) {
                            showSharesList();
                        } else {
                            layoutBrowser.setVisibility(View.VISIBLE);
                            layoutShares.setVisibility(View.GONE);
                            clearNavigationHistory();
                            loadPath("/");
                        }
                    } else {
                        showError(message);
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    showProgress(false);
                    showError("连接失败: " + e.getMessage());
                });
            }
        }).start();
    }
    
    private void showSharesList() {
        try {
            availableShares.clear();
            String sharesJson = connectionManager.callAttr("get_available_shares_json").toString();
            JSONArray sharesArray = new JSONArray(sharesJson);
            
            for (int i = 0; i < sharesArray.length(); i++) {
                availableShares.add(sharesArray.getString(i));
            }
            
            isViewingShares = true;
            layoutBrowser.setVisibility(View.GONE);
            layoutShares.setVisibility(View.VISIBLE);
            
            ListView lvShares = (ListView) layoutShares.getChildAt(1);
            ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_list_item_1, availableShares);
            lvShares.setAdapter(adapter);
            
        } catch (Exception e) {
            showError("获取共享列表失败: " + e.getMessage());
        }
    }
    
    private void selectShare(String shareName) {
        connectionManager.callAttr("set_current_share", shareName);
        isViewingShares = false;
        layoutShares.setVisibility(View.GONE);
        layoutBrowser.setVisibility(View.VISIBLE);
        clearNavigationHistory();
        loadPath("/");
    }
    
    private void clearNavigationHistory() {
        backStack.clear();
        forwardStack.clear();
        updateNavigationButtons();
    }
    
    private void updateNavigationButtons() {
        btnBack.setEnabled(!backStack.isEmpty());
        btnForward.setEnabled(!forwardStack.isEmpty());
    }
    
    private void goBack() {
        if (backStack.isEmpty()) {
            Toast.makeText(this, "没有后退历史", Toast.LENGTH_SHORT).show();
            return;
        }
        
        forwardStack.push(currentPath);
        String previousPath = backStack.pop();
        loadPathWithoutHistory(previousPath);
        updateNavigationButtons();
    }
    
    private void goForward() {
        if (forwardStack.isEmpty()) {
            Toast.makeText(this, "没有前进历史", Toast.LENGTH_SHORT).show();
            return;
        }
        
        backStack.push(currentPath);
        String nextPath = forwardStack.pop();
        loadPathWithoutHistory(nextPath);
        updateNavigationButtons();
    }
    
    private void goHome() {
        if (isViewingShares) {
            return;
        }
        
        backStack.push(currentPath);
        forwardStack.clear();
        showSharesList();
        updateNavigationButtons();
    }
    
    private void loadPathWithoutHistory(String path) {
        showProgress(true);
        currentPath = path;
        
        new Thread(() -> {
            try {
                fileBrowser.callAttr("load_path", path);
                String filesJson = fileBrowser.callAttr("get_current_files_json").toString();
                JSONArray jsonArray = new JSONArray(filesJson);
                
                final List<Map<String, Object>> newFileList = new ArrayList<>();
                for (int i = 0; i < jsonArray.length(); i++) {
                    JSONObject fileObj = jsonArray.getJSONObject(i);
                    Map<String, Object> fileData = new HashMap<>();
                    fileData.put("filename", fileObj.optString("filename", ""));
                    fileData.put("isDirectory", fileObj.optBoolean("isDirectory", false));
                    fileData.put("file_size_str", fileObj.optString("file_size_str", ""));
                    fileData.put("last_write_time_str", fileObj.optString("last_write_time_str", ""));
                    newFileList.add(fileData);
                }
                
                mainHandler.post(() -> {
                    showProgress(false);
                    fileAdapter.updateData(newFileList);
                    tvPath.setText(path);
                    updateClipboardUI();
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    showProgress(false);
                    showError("加载目录失败: " + e.getMessage());
                });
            }
        }).start();
    }
    
    private void saveConnection() {
        String serverIp = etServerIp.getText().toString().trim();
        String port = etPort.getText().toString().trim();
        String username = etUsername.getText().toString().trim();
        String password = etPassword.getText().toString().trim();
        String shareName = etShareName.getText().toString().trim();
        
        if (serverIp.isEmpty()) {
            showError("请输入服务器IP");
            return;
        }
        
        if (connectionManager == null) {
            showError("连接管理器未初始化，请重启应用");
            return;
        }
        
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("保存连接");
        
        final EditText input = new EditText(this);
        input.setHint("连接名称");
        builder.setView(input);
        
        builder.setPositiveButton("保存", (dialog, which) -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) {
                Toast.makeText(this, "请输入连接名称", Toast.LENGTH_SHORT).show();
                return;
            }
            
            final String jsonStr;
            try {
                JSONObject connData = new JSONObject();
                connData.put("name", name);
                connData.put("server_ip", serverIp);
                connData.put("port", port);
                connData.put("username", username);
                connData.put("password", password);
                connData.put("share_name", shareName);
                jsonStr = connData.toString();
            } catch (Exception e) {
                showError("构建数据失败: " + e.getMessage());
                return;
            }
            
            new Thread(() -> {
                try {
                    String resultJson = connectionManager.callAttr("save_connection_json", jsonStr).toString();
                    JSONArray resultArray = new JSONArray(resultJson);
                    boolean success = resultArray.getBoolean(0);
                    String message = resultArray.getString(1);
                    
                    mainHandler.post(() -> {
                        if (success) {
                            Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
                            loadConnections();
                        } else {
                            showError(message);
                        }
                    });
                } catch (Exception e) {
                    mainHandler.post(() -> showError("保存失败: " + e.getMessage()));
                }
            }).start();
        });
        builder.setNegativeButton("取消", null);
        builder.show();
    }
    
    private void deleteConnection() {
        if (savedConnections == null || savedConnections.length() == 0) {
            Toast.makeText(this, "没有保存的连接", Toast.LENGTH_SHORT).show();
            return;
        }
        
        List<String> connList = new ArrayList<>();
        java.util.Iterator<String> keys = savedConnections.keys();
        while (keys.hasNext()) {
            connList.add(keys.next());
        }
        
        String[] connArray = connList.toArray(new String[0]);
        
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("选择要删除的连接");
        builder.setItems(connArray, (dialog, which) -> {
            String connName = connArray[which];
            new AlertDialog.Builder(this)
                .setTitle("确认删除")
                .setMessage("确定要删除连接 \"" + connName + "\" 吗？")
                .setPositiveButton("删除", (d, w) -> {
                    performDeleteConnection(connName);
                })
                .setNegativeButton("取消", null)
                .show();
        });
        builder.setNegativeButton("取消", null);
        builder.show();
    }
    
    private void performDeleteConnection(String name) {
        new Thread(() -> {
            try {
                String resultJson = connectionManager.callAttr("delete_connection", name).toString();
                JSONArray resultArray = new JSONArray(resultJson);
                boolean success = resultArray.getBoolean(0);
                String message = resultArray.getString(1);
                
                mainHandler.post(() -> {
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
                    if (success) {
                        loadConnections();
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> showError("删除失败: " + e.getMessage()));
            }
        }).start();
    }
    
    private void disconnect() {
        connectionManager.callAttr("disconnect");
        layoutConnect.setVisibility(View.VISIBLE);
        layoutBrowser.setVisibility(View.GONE);
        layoutShares.setVisibility(View.GONE);
        tvStatus.setText("未连接");
        fileDataList.clear();
        fileAdapter.notifyDataSetChanged();
        fileBrowser.callAttr("clear_clipboard");
        updateClipboardUI();
        clearNavigationHistory();
        isViewingShares = false;
    }
    
    private void loadPath(String path) {
        if (!currentPath.equals(path)) {
            backStack.push(currentPath);
            forwardStack.clear();
            currentPath = path;
            updateNavigationButtons();
        }
        
        loadPathWithoutHistory(path);
    }
    
    private void navigateUp() {
        new Thread(() -> {
            try {
                fileBrowser.callAttr("navigate_up");
                String newPath = fileBrowser.callAttr("get_current_path").toString();
                mainHandler.post(() -> loadPath(newPath));
            } catch (Exception e) {
                mainHandler.post(() -> showError("返回上级失败: " + e.getMessage()));
            }
        }).start();
    }
    
    private void refreshFileList() {
        loadPathWithoutHistory(currentPath);
    }
    
    private void onFileClick(int position) {
        if (position < 0 || position >= fileDataList.size()) {
            return;
        }
        
        Map<String, Object> fileData = fileDataList.get(position);
        String filename = (String) fileData.get("filename");
        boolean isDir = (Boolean) fileData.get("isDirectory");
        
        if (isDir) {
            String newPath;
            if (currentPath.equals("/")) {
                newPath = "/" + filename;
            } else {
                newPath = currentPath + "/" + filename;
            }
            loadPath(newPath);
        } else {
            showFileOperationDialog(position);
        }
    }
    
    private void showFileOperationDialog(int position) {
        if (position < 0 || position >= fileDataList.size()) {
            return;
        }
        
        Map<String, Object> fileData = fileDataList.get(position);
        String filename = (String) fileData.get("filename");
        boolean isDir = (Boolean) fileData.get("isDirectory");
        
        String[] options;
        if (isDir) {
            options = new String[]{"打开", "重命名", "复制", "剪切", "删除"};
        } else {
            options = new String[]{"打开/下载", "断点续传下载", "重命名", "复制", "剪切", "删除"};
        }
        
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle((isDir ? "📁 " : "📄 ") + filename);
        builder.setItems(options, (dialog, which) -> {
            if (isDir) {
                switch (which) {
                    case 0: onFileClick(position); break;
                    case 1: showRenameDialog(filename); break;
                    case 2: copyToClipboard(filename, isDir); break;
                    case 3: cutToClipboard(filename, isDir); break;
                    case 4: showDeleteConfirmDialog(filename, isDir); break;
                }
            } else {
                switch (which) {
                    case 0: downloadAndOpenFile(filename); break;
                    case 1: downloadWithResume(filename); break;
                    case 2: showRenameDialog(filename); break;
                    case 3: copyToClipboard(filename, isDir); break;
                    case 4: cutToClipboard(filename, isDir); break;
                    case 5: showDeleteConfirmDialog(filename, isDir); break;
                }
            }
        });
        builder.setNegativeButton("取消", null);
        builder.show();
    }
    
    private void selectFileToUpload() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent, REQUEST_CODE_UPLOAD_FILE);
    }
    
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        
        if (requestCode == REQUEST_CODE_UPLOAD_FILE && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri != null) {
                uploadFile(uri);
            }
        } else if (requestCode == REQUEST_CODE_SELECT_DOWNLOAD_DIR && resultCode == RESULT_OK && data != null) {
            Uri treeUri = data.getData();
            if (treeUri != null && pendingDownloadFilename != null) {
                getContentResolver().takePersistableUriPermission(
                    treeUri, 
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                );
                
                startDownloadToUri(pendingDownloadFilename, pendingDownloadTransferKey, treeUri);
            }
            pendingDownloadFilename = null;
            pendingDownloadTransferKey = null;
        }
    }
    
    private void uploadFile(Uri uri) {
        try {
            final String fileName = getFileNameFromUri(uri);
            showTransferUI(true, "上传: " + fileName);

            // 能拿到真实文件路径时直接上传，避免先拷一份到缓存导致双倍磁盘占用
            final String directPath = resolveDirectFilePath(uri);

            new Thread(() -> {
                java.io.File tempFile = null;
                try {
                    String uploadPath;
                    if (directPath != null) {
                        uploadPath = directPath;
                    } else {
                        java.io.InputStream inputStream = getContentResolver().openInputStream(uri);
                        if (inputStream == null) {
                            mainHandler.post(() -> {
                                hideTransferUI();
                                showError("无法读取文件");
                            });
                            return;
                        }

                        tempFile = new java.io.File(getCacheDir(),
                                "upload_temp_" + System.currentTimeMillis() + "_" + sanitizeFileName(fileName));
                        java.io.FileOutputStream fos = new java.io.FileOutputStream(tempFile);
                        byte[] buffer = new byte[8192];
                        int bytesRead;
                        long copied = 0;

                        while ((bytesRead = inputStream.read(buffer)) != -1) {
                            if (cancelTransfer) {
                                inputStream.close();
                                fos.close();
                                mainHandler.post(() -> {
                                    hideTransferUI();
                                    Toast.makeText(this, "上传已取消", Toast.LENGTH_SHORT).show();
                                });
                                return;
                            }
                            fos.write(buffer, 0, bytesRead);
                            copied += bytesRead;
                            final long copiedNow = copied;
                            mainHandler.post(() -> tvTransferProgress.setText(
                                    "准备上传: " + fileName + "  " + formatSize(copiedNow)));
                        }

                        inputStream.close();
                        fos.close();
                        uploadPath = tempFile.getAbsolutePath();
                    }

                    String resultJson = fileBrowser.callAttr("upload_file", fileName, uploadPath).toString();
                    JSONObject result = new JSONObject(resultJson);
                    boolean success = result.optBoolean("success", false);
                    boolean cancelled = result.optBoolean("cancelled", false);
                    String message = result.optString("message", "");

                    mainHandler.post(() -> {
                        hideTransferUI();
                        if (success) {
                            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
                            refreshFileList();
                        } else if (cancelled) {
                            Toast.makeText(this, "上传已取消", Toast.LENGTH_SHORT).show();
                        } else {
                            showError(message);
                        }
                    });

                } catch (Exception e) {
                    mainHandler.post(() -> {
                        hideTransferUI();
                        showError("上传失败: " + e.getMessage());
                    });
                } finally {
                    if (tempFile != null) {
                        tempFile.delete();
                    }
                }
            }).start();

        } catch (Exception e) {
            showError("上传失败: " + e.getMessage());
        }
    }

    private String getFileNameFromUri(Uri uri) {
        String fileName = "upload_file";
        String scheme = uri.getScheme();
        
        if (scheme != null && scheme.equals("content")) {
            android.database.Cursor cursor = getContentResolver().query(uri, null, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (nameIndex >= 0) {
                    fileName = cursor.getString(nameIndex);
                }
                cursor.close();
            }
        } else if (scheme != null && scheme.equals("file")) {
            fileName = new java.io.File(uri.getPath()).getName();
        }
        
        return fileName;
    }
    
    private void downloadAndOpenFile(String filename) {
        showTransferUI(true, "下载: " + filename);
        
        new Thread(() -> {
            try {
                java.io.File cacheDir = new java.io.File(getCacheDir(), "downloads");
                if (!cacheDir.exists()) {
                    cacheDir.mkdirs();
                }
                
                String localPath = cacheDir.getAbsolutePath() + "/" + filename;
                String resultJson = fileBrowser.callAttr("download_file", filename, cacheDir.getAbsolutePath()).toString();
                JSONArray resultArray = new JSONArray(resultJson);
                
                boolean success = resultArray.getBoolean(0);
                String message = resultArray.getString(1);
                
                mainHandler.post(() -> {
                    hideTransferUI();
                    
                    if (success) {
                        openFileWithSystemApp(localPath, filename);
                    } else {
                        showError(message);
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    hideTransferUI();
                    showError("下载失败: " + e.getMessage());
                });
            }
        }).start();
    }
    
    private void downloadWithResume(String filename) {
        try {
            String serverIp = connectionManager.callAttr("get_current_server_ip").toString();
            String share = connectionManager.callAttr("get_current_share").toString();
            String transferKey = serverIp + "_" + share + "_" + currentPath + "/" + filename;
            
            TransferInfo info = transferRecords.get(transferKey);
            
            if (info != null) {
                new AlertDialog.Builder(this)
                    .setTitle("断点续传")
                    .setMessage("发现未完成的下载记录，已下载 " + formatSize(info.transferredBytes) + "。\n是否继续下载？")
                    .setPositiveButton("继续", (d, w) -> resumeDownload(filename, transferKey, info))
                    .setNegativeButton("重新下载", (d, w) -> selectDownloadLocation(filename, transferKey))
                    .setNeutralButton("删除记录", (d, w) -> {
                        transferRecords.remove(transferKey);
                        saveTransferRecords();
                        Toast.makeText(this, "下载记录已删除", Toast.LENGTH_SHORT).show();
                    })
                    .show();
            } else {
                selectDownloadLocation(filename, transferKey);
            }
        } catch (Exception e) {
            showError("初始化下载失败: " + e.getMessage());
        }
    }
    
    private void selectDownloadLocation(String filename, String transferKey) {
        String[] options = {"应用下载目录", "选择其他位置"};
        
        new AlertDialog.Builder(this)
            .setTitle("选择保存位置")
            .setItems(options, (dialog, which) -> {
                if (which == 0) {
                    String localPath;
                    java.io.File downloadDir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                    if (downloadDir != null) {
                        localPath = downloadDir.getAbsolutePath() + "/" + filename;
                    } else {
                        localPath = getFilesDir().getAbsolutePath() + "/" + filename;
                    }
                    
                    TransferInfo info = new TransferInfo();
                    info.remotePath = currentPath.equals("/") ? "/" + filename : currentPath + "/" + filename;
                    info.localPath = localPath;
                    info.transferredBytes = 0;
                    info.totalBytes = 0;
                    info.isDownload = true;
                    
                    transferRecords.put(transferKey, info);
                    saveTransferRecords();
                    
                    performDownload(filename, transferKey, info);
                } else {
                    pendingDownloadFilename = filename;
                    pendingDownloadTransferKey = transferKey;
                    
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                    intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                    startActivityForResult(intent, REQUEST_CODE_SELECT_DOWNLOAD_DIR);
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }
    
    private void resumeDownload(String filename, String transferKey, TransferInfo info) {
        if (info.useSaf && info.treeUriString != null) {
            Uri treeUri = Uri.parse(info.treeUriString);
            performDownloadToUri(filename, transferKey, info, treeUri);
        } else {
            performDownload(filename, transferKey, info);
        }
    }
    
    private void performDownload(String filename, String transferKey, TransferInfo info) {
        showTransferUI(true, "下载: " + filename);

        new Thread(() -> {
            try {
                String resultJson = fileBrowser.callAttr("download_file_resume",
                        filename,
                        info.localPath,
                        info.transferredBytes).toString();

                JSONObject result = new JSONObject(resultJson);
                boolean success = result.optBoolean("success", false);
                boolean cancelled = result.optBoolean("cancelled", false);
                String message = result.optString("message", "");
                long totalBytes = result.optLong("total_bytes", 0);
                long transferredBytes = result.optLong("transferred_bytes", 0);

                if (success) {
                    transferRecords.remove(transferKey);
                    saveTransferRecords();
                    mainHandler.post(() -> {
                        hideTransferUI();
                        Toast.makeText(this, "下载完成: " + filename, Toast.LENGTH_SHORT).show();
                    });
                } else if (cancelled) {
                    info.transferredBytes = transferredBytes;
                    info.totalBytes = totalBytes;
                    transferRecords.put(transferKey, info);
                    saveTransferRecords();
                    mainHandler.post(() -> {
                        hideTransferUI();
                        Toast.makeText(this, "下载已取消，可稍后继续", Toast.LENGTH_SHORT).show();
                    });
                } else {
                    info.transferredBytes = transferredBytes;
                    info.totalBytes = totalBytes;
                    transferRecords.put(transferKey, info);
                    saveTransferRecords();
                    mainHandler.post(() -> {
                        hideTransferUI();
                        showError(message);
                    });
                }

            } catch (Exception e) {
                mainHandler.post(() -> {
                    hideTransferUI();
                    showError("下载失败: " + e.getMessage());
                });
            }
        }).start();
    }

    private void cancelCurrentTransfer() {
        if (cancelTransfer) {
            return;
        }
        cancelTransfer = true;
        tvTransferProgress.setText("正在取消…");
        btnCancelTransfer.setEnabled(false);

        // 取消信号必须交给 Python 侧：阻塞中的 SMB 读写只在块边界检查该标志
        new Thread(() -> {
            try {
                connectionManager.callAttr("cancel_transfer");
            } catch (Exception e) {
                mainHandler.post(() -> showError("取消失败: " + e.getMessage()));
            }
        }).start();
    }

    private void startTransferProgressPolling() {
        stopTransferProgressPolling();
        transferProgressRunning = true;
        transferProgressThread = new Thread(() -> {
            while (transferProgressRunning) {
                try {
                    String stateJson = connectionManager.callAttr("get_transfer_state_json").toString();
                    JSONObject state = new JSONObject(stateJson);
                    if (state.optBoolean("active", false)) {
                        long transferred = state.optLong("transferred", 0);
                        long total = state.optLong("total", 0);
                        String kind = state.optString("kind", "");
                        String name = state.optString("name", "");
                        String opText = "upload".equals(kind) ? "上传" : "下载";
                        final int percent = total > 0 ? (int) Math.min(100, transferred * 100 / total) : 0;
                        final String text = total > 0
                                ? (opText + ": " + name + "  " + formatSize(transferred)
                                   + " / " + formatSize(total) + "  " + percent + "%")
                                : (opText + ": " + name + "  " + formatSize(transferred));
                        mainHandler.post(() -> {
                            progressBarTransfer.setProgress(percent);
                            tvTransferProgress.setText(text);
                        });
                    }
                } catch (Exception ignored) {
                    // 轮询失败不影响传输本身
                }
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    break;
                }
            }
        });
        transferProgressThread.start();
    }

    private void stopTransferProgressPolling() {
        transferProgressRunning = false;
        if (transferProgressThread != null) {
            transferProgressThread.interrupt();
            transferProgressThread = null;
        }
    }

    private static String sanitizeFileName(String name) {
        if (name == null || name.isEmpty()) {
            return "file";
        }
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '.' || c == '_' || c == '-') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        return sb.toString();
    }

    private String resolveDirectFilePath(Uri uri) {
        try {
            if (uri != null && "file".equals(uri.getScheme())) {
                String path = uri.getPath();
                if (path != null && new java.io.File(path).exists()) {
                    return path;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private void showTransferUI(boolean show, String message) {
        layoutTransfer.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            cancelTransfer = false;
            isTransferring = true;
            btnCancelTransfer.setEnabled(true);
            tvTransferProgress.setText(message);
            progressBarTransfer.setProgress(0);
            startTransferProgressPolling();
        } else {
            stopTransferProgressPolling();
        }
    }

    private void hideTransferUI() {
        stopTransferProgressPolling();
        layoutTransfer.setVisibility(View.GONE);
        isTransferring = false;
        cancelTransfer = false;
        btnCancelTransfer.setEnabled(true);
        progressBarTransfer.setProgress(0);
    }

    private String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024 * 1024 * 1024) return String.format("%.1f MB", bytes / (1024.0 * 1024));
        return String.format("%.1f GB", bytes / (1024.0 * 1024 * 1024));
    }
    
    private void openFileWithSystemApp(String filePath, String filename) {
        try {
            java.io.File file = new java.io.File(filePath);
            if (!file.exists()) {
                showError("文件不存在: " + filePath);
                return;
            }
            
            android.net.Uri uri;
            Intent intent = new Intent(Intent.ACTION_VIEW);
            
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                uri = androidx.core.content.FileProvider.getUriForFile(
                    this,
                    getPackageName() + ".fileprovider",
                    file
                );
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } else {
                uri = android.net.Uri.fromFile(file);
            }
            
            String mimeType = getMimeType(filename);
            intent.setDataAndType(uri, mimeType);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            
            try {
                startActivity(intent);
            } catch (android.content.ActivityNotFoundException e) {
                showError("没有应用可以打开此文件类型: " + mimeType);
            }
        } catch (Exception e) {
            showError("打开文件失败: " + e.getMessage());
        }
    }
    
    private String getMimeType(String filename) {
        String extension = filename.substring(filename.lastIndexOf(".") + 1).toLowerCase();
        
        switch (extension) {
            case "txt": return "text/plain";
            case "pdf": return "application/pdf";
            case "doc": return "application/msword";
            case "docx": return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "xls": return "application/vnd.ms-excel";
            case "xlsx": return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "ppt": return "application/vnd.ms-powerpoint";
            case "pptx": return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            case "jpg":
            case "jpeg": return "image/jpeg";
            case "png": return "image/png";
            case "gif": return "image/gif";
            case "bmp": return "image/bmp";
            case "webp": return "image/webp";
            case "mp3": return "audio/mpeg";
            case "mp4": return "video/mp4";
            case "avi": return "video/x-msvideo";
            case "mkv": return "video/x-matroska";
            case "zip": return "application/zip";
            case "rar": return "application/x-rar-compressed";
            case "7z": return "application/x-7z-compressed";
            case "html":
            case "htm": return "text/html";
            case "xml": return "application/xml";
            case "json": return "application/json";
            case "csv": return "text/csv";
            default: return "application/octet-stream";
        }
    }
    
    private void showCreateDirectoryDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("新建目录");
        
        final EditText input = new EditText(this);
        input.setHint("目录名称");
        builder.setView(input);
        
        builder.setPositiveButton("创建", (dialog, which) -> {
            String dirName = input.getText().toString().trim();
            if (dirName.isEmpty()) {
                Toast.makeText(this, "请输入目录名称", Toast.LENGTH_SHORT).show();
                return;
            }
            createDirectory(dirName);
        });
        builder.setNegativeButton("取消", null);
        builder.show();
    }
    
    private void createDirectory(String dirName) {
        new Thread(() -> {
            try {
                String resultJson = fileBrowser.callAttr("create_directory", dirName).toString();
                JSONArray resultArray = new JSONArray(resultJson);
                boolean success = resultArray.getBoolean(0);
                String message = resultArray.getString(1);
                
                mainHandler.post(() -> {
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
                    if (success) {
                        refreshFileList();
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> showError("创建目录失败: " + e.getMessage()));
            }
        }).start();
    }
    
    private void showRenameDialog(String oldName) {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("重命名");
        
        final EditText input = new EditText(this);
        input.setText(oldName);
        input.selectAll();
        builder.setView(input);
        
        builder.setPositiveButton("确定", (dialog, which) -> {
            String newName = input.getText().toString().trim();
            if (newName.isEmpty() || newName.equals(oldName)) {
                return;
            }
            renameItem(oldName, newName);
        });
        builder.setNegativeButton("取消", null);
        builder.show();
    }
    
    private void renameItem(String oldName, String newName) {
        new Thread(() -> {
            try {
                String resultJson = fileBrowser.callAttr("rename_item", oldName, newName).toString();
                JSONArray resultArray = new JSONArray(resultJson);
                boolean success = resultArray.getBoolean(0);
                String message = resultArray.getString(1);
                
                mainHandler.post(() -> {
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
                    if (success) {
                        refreshFileList();
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> showError("重命名失败: " + e.getMessage()));
            }
        }).start();
    }
    
    private void showDeleteConfirmDialog(String filename, boolean isDir) {
        String type = isDir ? "目录" : "文件";
        new AlertDialog.Builder(this)
            .setTitle("确认删除")
            .setMessage("确定要删除" + type + " \"" + filename + "\" 吗？")
            .setPositiveButton("删除", (dialog, which) -> deleteItem(filename, isDir))
            .setNegativeButton("取消", null)
            .show();
    }
    
    private void deleteItem(String filename, boolean isDir) {
        new Thread(() -> {
            try {
                String resultJson = fileBrowser.callAttr("delete_item", filename, isDir).toString();
                JSONArray resultArray = new JSONArray(resultJson);
                boolean success = resultArray.getBoolean(0);
                String message = resultArray.getString(1);
                
                mainHandler.post(() -> {
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
                    if (success) {
                        refreshFileList();
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> showError("删除失败: " + e.getMessage()));
            }
        }).start();
    }
    
    private void copyToClipboard(String filename, boolean isDir) {
        try {
            String resultJson = fileBrowser.callAttr("copy_to_clipboard", filename, isDir).toString();
            JSONArray resultArray = new JSONArray(resultJson);
            boolean success = resultArray.getBoolean(0);
            String message = resultArray.getString(1);
            
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            updateClipboardUI();
        } catch (Exception e) {
            showError("复制失败: " + e.getMessage());
        }
    }
    
    private void cutToClipboard(String filename, boolean isDir) {
        try {
            String resultJson = fileBrowser.callAttr("cut_to_clipboard", filename, isDir).toString();
            JSONArray resultArray = new JSONArray(resultJson);
            boolean success = resultArray.getBoolean(0);
            String message = resultArray.getString(1);
            
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            updateClipboardUI();
        } catch (Exception e) {
            showError("剪切失败: " + e.getMessage());
        }
    }
    
    private void pasteFromClipboard() {
        new Thread(() -> {
            try {
                String resultJson = fileBrowser.callAttr("paste_from_clipboard").toString();
                JSONArray resultArray = new JSONArray(resultJson);
                boolean success = resultArray.getBoolean(0);
                String message = resultArray.getString(1);
                
                mainHandler.post(() -> {
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
                    if (success) {
                        refreshFileList();
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> showError("粘贴失败: " + e.getMessage()));
            }
        }).start();
    }
    
    private void updateClipboardUI() {
        try {
            boolean hasClipboard = fileBrowser.callAttr("has_clipboard").toBoolean();
            btnPaste.setEnabled(hasClipboard);
            
            if (hasClipboard) {
                String clipboardInfo = fileBrowser.callAttr("get_clipboard_info").toString();
                JSONObject info = new JSONObject(clipboardInfo);
                String operation = info.optString("operation", "");
                String filename = info.optString("filename", "");
                String opText = "copy".equals(operation) ? "复制" : "剪切";
                tvClipboard.setText("剪贴板: " + opText + " - " + filename);
                tvClipboard.setVisibility(View.VISIBLE);
            } else {
                tvClipboard.setVisibility(View.GONE);
            }
        } catch (Exception e) {
            btnPaste.setEnabled(false);
            tvClipboard.setVisibility(View.GONE);
        }
    }
    
    private void loadConnections() {
        try {
            String connectionsJson = connectionManager.callAttr("get_all_connections_json").toString();
            savedConnections = new JSONObject(connectionsJson);
            
            List<String> connList = new ArrayList<>();
            java.util.Iterator<String> keys = savedConnections.keys();
            while (keys.hasNext()) {
                connList.add(keys.next());
            }
            
            if (connList.isEmpty()) {
                Toast.makeText(this, "没有保存的连接", Toast.LENGTH_SHORT).show();
                return;
            }
            
            spinnerConnections.setOnItemSelectedListener(null);
            
            ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, connList);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spinnerConnections.setAdapter(adapter);
            
            spinnerConnections.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                    String connName = connList.get(position);
                    try {
                        JSONObject connData = savedConnections.getJSONObject(connName);
                        
                        etServerIp.setText(connData.optString("server_ip", ""));
                        etPort.setText(connData.optString("port", "445"));
                        etUsername.setText(connData.optString("username", ""));
                        etPassword.setText(connData.optString("password", ""));
                        etShareName.setText(connData.optString("share_name", ""));
                    } catch (Exception e) {
                        System.out.println("加载连接数据失败: " + e.getMessage());
                    }
                }
                
                @Override
                public void onNothingSelected(AdapterView<?> parent) {}
            });
            
        } catch (Exception e) {
            showError("加载连接失败: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    private void showProgress(boolean show) {
        progressBar.setVisibility(show ? View.VISIBLE : View.GONE);
    }
    
    private void showError(String message) {
        new AlertDialog.Builder(this)
            .setTitle("错误")
            .setMessage(message)
            .setPositiveButton("确定", null)
            .show();
    }
    
    @SuppressWarnings("unchecked")
    private void loadTransferRecords() {
        try {
            File file = new File(getFilesDir(), TRANSFER_RECORDS_FILE);
            if (file.exists()) {
                ObjectInputStream ois = new ObjectInputStream(new FileInputStream(file));
                transferRecords = (Map<String, TransferInfo>) ois.readObject();
                ois.close();
            }
        } catch (Exception e) {
            transferRecords = new ConcurrentHashMap<>();
        }
    }
    
    private void saveTransferRecords() {
        try {
            File file = new File(getFilesDir(), TRANSFER_RECORDS_FILE);
            ObjectOutputStream oos = new ObjectOutputStream(new FileOutputStream(file));
            oos.writeObject(transferRecords);
            oos.close();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
    
    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, 
            @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSION_REQUEST_CODE) {
            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    Toast.makeText(this, "部分权限被拒绝，功能可能受限", Toast.LENGTH_LONG).show();
                    break;
                }
            }
        }
    }
    
    @Override
    public void onBackPressed() {
        if (layoutBrowser.getVisibility() == View.VISIBLE) {
            if (!backStack.isEmpty()) {
                goBack();
            } else if (!isViewingShares) {
                showSharesList();
            } else {
                disconnect();
            }
        } else if (layoutShares.getVisibility() == View.VISIBLE) {
            disconnect();
        } else {
            super.onBackPressed();
        }
    }
    
    private static class TransferInfo implements java.io.Serializable {
        String remotePath;
        String localPath;
        String treeUriString;
        long transferredBytes;
        long totalBytes;
        boolean isDownload;
        boolean useSaf;
    }
    
    private void startDownloadToUri(String filename, String transferKey, Uri treeUri) {
        TransferInfo info = new TransferInfo();
        info.remotePath = currentPath.equals("/") ? "/" + filename : currentPath + "/" + filename;
        info.localPath = filename;
        info.treeUriString = treeUri.toString();
        info.transferredBytes = 0;
        info.totalBytes = 0;
        info.isDownload = true;
        info.useSaf = true;
        
        transferRecords.put(transferKey, info);
        saveTransferRecords();
        
        performDownloadToUri(filename, transferKey, info, treeUri);
    }
    
    private void performDownloadToUri(String filename, String transferKey, TransferInfo info, Uri treeUri) {
        showTransferUI(true, "下载: " + filename);

        new Thread(() -> {
            try {
                String safeFilename = sanitizeFileName(filename);
                java.io.File tempFile = new java.io.File(getCacheDir(),
                        "download_temp_" + System.currentTimeMillis() + "_" + safeFilename);

                if (tempFile.exists()) {
                    tempFile.delete();
                }

                if (info.transferredBytes > 0) {
                    java.io.File existingFile = new java.io.File(getCacheDir(), "download_resume_" + safeFilename);
                    if (existingFile.exists() && existingFile.length() >= info.transferredBytes) {
                        tempFile = existingFile;
                    } else {
                        info.transferredBytes = 0;
                    }
                }

                final java.io.File finalTempFile = tempFile;
                String resultJson = fileBrowser.callAttr("download_file_resume",
                        filename,
                        finalTempFile.getAbsolutePath(),
                        info.transferredBytes).toString();

                JSONObject result = new JSONObject(resultJson);
                boolean success = result.optBoolean("success", false);
                boolean cancelled = result.optBoolean("cancelled", false);
                String message = result.optString("message", "");
                long totalBytes = result.optLong("total_bytes", 0);
                long transferredBytes = result.optLong("transferred_bytes", 0);

                if (success) {
                    Uri documentUri = getOrCreateDocumentUri(treeUri, filename);
                    if (documentUri != null) {
                        boolean copySuccess = copyTempFileToUri(finalTempFile, documentUri);
                        if (copySuccess) {
                            finalTempFile.delete();
                            transferRecords.remove(transferKey);
                            saveTransferRecords();
                            mainHandler.post(() -> {
                                hideTransferUI();
                                Toast.makeText(this, "下载完成: " + filename, Toast.LENGTH_SHORT).show();
                            });
                        } else {
                            finalTempFile.delete();
                            mainHandler.post(() -> {
                                hideTransferUI();
                                showError("保存文件到指定目录失败");
                            });
                        }
                    } else {
                        finalTempFile.delete();
                        mainHandler.post(() -> {
                            hideTransferUI();
                            showError("无法在目标目录创建文件");
                        });
                    }
                } else if (cancelled) {
                    info.transferredBytes = transferredBytes;
                    info.totalBytes = totalBytes;
                    transferRecords.put(transferKey, info);
                    saveTransferRecords();
                    mainHandler.post(() -> {
                        hideTransferUI();
                        Toast.makeText(this, "下载已取消，可稍后继续", Toast.LENGTH_SHORT).show();
                    });
                } else {
                    finalTempFile.delete();
                    mainHandler.post(() -> {
                        hideTransferUI();
                        showError(message);
                    });
                }

            } catch (Exception e) {
                mainHandler.post(() -> {
                    hideTransferUI();
                    showError("下载失败: " + e.getMessage());
                });
            }
        }).start();
    }

    private Uri createDocumentUri(Uri treeUri, String filename) {
        try {
            String treeDocumentId = android.provider.DocumentsContract.getTreeDocumentId(treeUri);
            Uri documentsTreeUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocumentId);
            
            String mimeType = getMimeType(filename);
            
            Uri documentUri = android.provider.DocumentsContract.createDocument(
                getContentResolver(),
                documentsTreeUri,
                mimeType,
                filename
            );
            
            return documentUri;
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }
    
    private Uri getOrCreateDocumentUri(Uri treeUri, String filename) {
        try {
            String treeDocumentId = android.provider.DocumentsContract.getTreeDocumentId(treeUri);
            Uri documentsTreeUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocumentId);
            
            Uri childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocumentId);
            android.database.Cursor cursor = getContentResolver().query(
                childrenUri,
                new String[]{android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID, android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                null, null, null
            );
            
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    String docId = cursor.getString(0);
                    String docName = cursor.getString(1);
                    if (filename.equals(docName)) {
                        cursor.close();
                        return android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                    }
                }
                cursor.close();
            }
            
            String mimeType = getMimeType(filename);
            return android.provider.DocumentsContract.createDocument(
                getContentResolver(),
                documentsTreeUri,
                mimeType,
                filename
            );
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }
    
    private boolean copyTempFileToUri(java.io.File tempFile, Uri documentUri) {
        try {
            java.io.FileInputStream fis = new java.io.FileInputStream(tempFile);
            java.io.OutputStream os = getContentResolver().openOutputStream(documentUri);
            
            if (os == null) {
                fis.close();
                return false;
            }
            
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = fis.read(buffer)) != -1) {
                os.write(buffer, 0, bytesRead);
            }
            
            fis.close();
            os.close();
            return true;
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }
}
