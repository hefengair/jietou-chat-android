package org.jietou.chat;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.*;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.*;

import java.io.*;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@SuppressLint("MissingPermission") // Each entry to the Bluetooth UI checks CONNECT first.
public final class MainActivity extends Activity {
    private static final UUID SERVICE = UUID.fromString("59a13f90-33c9-46e3-8f5a-39bb131abbee");
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private BluetoothAdapter adapter;
    private BluetoothServerSocket listener;
    private BluetoothSocket socket;
    private History history;
    private LinearLayout page;
    private TextView transcript;
    private EditText draft;
    private int generation;
    private String peer;
    private String name;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        BluetoothManager manager = getSystemService(BluetoothManager.class);
        adapter = manager == null ? null : manager.getAdapter();
        history = new History(this);
        ScrollView scroll = new ScrollView(this);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        page.setPadding(pad, pad, pad, pad);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        scroll.addView(page);
        setContentView(scroll);
        home("");
    }

    private void screen(String heading) {
        page.removeAllViews();
        label(heading, 26);
    }

    private TextView label(String value, int size) {
        TextView text = new TextView(this);
        text.setTextSize(size);
        text.setText(value);
        page.addView(text);
        return text;
    }

    private Button button(String value, Runnable click) {
        Button button = new Button(this);
        button.setText(value);
        button.setOnClickListener(view -> click.run());
        page.addView(button);
        return button;
    }

    private void home(String status) {
        reset();
        screen("街头聊天");
        if (!status.isEmpty()) label(status, 16);
        if (adapter == null) {
            label("这台设备没有可用的蓝牙适配器。", 16);
            return;
        }
        if (Build.VERSION.SDK_INT >= 31 &&
                checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            button("允许连接已配对的设备", () -> requestPermissions(
                    new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 1));
            return;
        }
        if (!adapter.isEnabled()) {
            label("请先在系统设置中打开蓝牙。", 16);
            button("刷新", () -> home(""));
            return;
        }
        label("与附近已配对的手机聊天。两个人都打开应用，一人等待招呼，另一人选择对方。", 16);
        button("我愿意接收一个招呼", this::listen);
        label("向已配对设备打招呼", 20);
        for (BluetoothDevice device : adapter.getBondedDevices()) {
            button(displayName(device), () -> dial(device));
        }
        button("刷新已配对设备", () -> home(""));
    }

    @Override public void onRequestPermissionsResult(int request, String[] perms, int[] results) {
        super.onRequestPermissionsResult(request, perms, results);
        home("");
    }

    private String displayName(BluetoothDevice device) {
        String value = device.getName();
        return value == null || value.isEmpty() ? device.getAddress() : value;
    }

    private void pending(String title) {
        screen(title);
        button("取消", () -> home(""));
    }

    // Socket ownership changes on the UI thread. Ignore callbacks from cancelled sessions.
    private void later(int session, Runnable task) {
        runOnUiThread(() -> {
            if (generation == session) task.run();
        });
    }

    private void listen() {
        final int session = generation;
        try {
            BluetoothServerSocket server = adapter.listenUsingRfcommWithServiceRecord("Jietou Chat", SERVICE);
            listener = server;
            pending("正在等待招呼…");
            new Thread(() -> {
                try {
                    BluetoothSocket incoming = server.accept();
                    runOnUiThread(() -> {
                        if (generation != session) { close(incoming); return; }
                        close(listener);
                        listener = null;
                        socket = incoming;
                        identify(incoming);
                        screen(name + " 想和你聊天");
                        button("接受", () -> accept(incoming, session));
                        button("拒绝", () -> home("已拒绝招呼"));
                    });
                } catch (IOException error) { failed(session); }
            }).start();
        } catch (IOException error) { failed(session); }
    }

    private void identify(BluetoothSocket link) {
        BluetoothDevice device = link.getRemoteDevice();
        peer = device.getAddress();
        name = displayName(device);
    }

    private void dial(BluetoothDevice device) {
        final int session = generation;
        try {
            BluetoothSocket link = device.createRfcommSocketToServiceRecord(SERVICE);
            socket = link;
            identify(link);
            pending("正在向 " + name + " 打招呼…");
            new Thread(() -> {
                try {
                    link.connect();
                    DataInputStream input = new DataInputStream(link.getInputStream());
                    if (!"JIETOU/1 OK".equals(input.readUTF())) throw new IOException("Unexpected handshake");
                    later(session, this::conversation);
                    readLoop(input, session);
                } catch (IOException error) { failed(session); }
            }).start();
        } catch (IOException error) { failed(session); }
    }

    private void accept(BluetoothSocket link, int session) {
        pending("正在建立会话…");
        new Thread(() -> {
            try {
                new DataOutputStream(link.getOutputStream()).writeUTF("JIETOU/1 OK");
                later(session, this::conversation);
                readLoop(new DataInputStream(link.getInputStream()), session);
            } catch (IOException error) { failed(session); }
        }).start();
    }

    private void readLoop(DataInputStream input, int session) throws IOException {
        while (true) {
            String message = input.readUTF();
            if (message.isEmpty() || message.length() > 2000) throw new IOException("Invalid message");
            later(session, () -> record("对方　" + message));
        }
    }

    private void conversation() {
        screen(name);
        transcript = label(history.recent(peer), 16);
        draft = new EditText(this);
        draft.setHint("写一条消息");
        draft.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(2000)});
        page.addView(draft);
        button("发送", this::send);
        button("结束聊天", () -> home("聊天已结束，记录已保存在本机。"));
    }

    private void send() {
        String value = draft.getText().toString().trim();
        if (value.isEmpty()) return;
        int session = generation;
        BluetoothSocket link = socket;
        draft.setText("");
        writer.execute(() -> {
            try {
                new DataOutputStream(link.getOutputStream()).writeUTF(value);
                later(session, () -> record("我　" + value));
            } catch (IOException error) { failed(session); }
        });
    }

    private void record(String line) {
        history.append(peer, line);
        transcript.setText(history.recent(peer));
    }

    private void failed(int session) {
        later(session, () -> home("连接已结束或未建立。请确认两台手机在附近，且对方已打开接收。"));
    }

    private static void close(Closeable resource) {
        try { if (resource != null) resource.close(); }
        catch (IOException ignored) { /* Socket already closed. */ }
    }

    private void reset() {
        generation++;
        close(listener);
        close(socket);
        listener = null;
        socket = null;
    }

    @Override protected void onDestroy() {
        reset();
        writer.shutdownNow();
        history.close();
        super.onDestroy();
    }
}
