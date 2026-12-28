package com.pyide.app;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.os.Bundle;
import android.util.Base64;
import android.webkit.*;
import java.io.*;
import java.lang.Process;
import java.security.KeyStore;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import org.json.*;

public class MainActivity extends Activity {
    WebView web;
    File projects;
    volatile Process proc;
    boolean keeping;
    final android.os.Handler ticker = new android.os.Handler(android.os.Looper.getMainLooper());
    final Runnable keepWatch = new Runnable() {
        @Override
        public void run() {
            Process p = proc;
            boolean active = (p != null && p.isAlive()) || !terms.isEmpty();
            if (active != keeping) {
                Intent service = new Intent(MainActivity.this, KeepAliveService.class);
                try {
                    if (active) {
                        if (android.os.Build.VERSION.SDK_INT >= 33)
                            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 9);
                        startForegroundService(service);
                    } else stopService(service);
                    keeping = active;
                } catch (RuntimeException ignored) {
                    // Android refuses to start it from the background; try again later
                }
            }
            ticker.postDelayed(this, 1500);
        }
    };
    // Terminals run beside the file runner, one process each
    final java.util.Map<Integer, Process> terms = new java.util.concurrent.ConcurrentHashMap<>();

    void stream(int id, Process p) {
        try (Reader r = new InputStreamReader(p.getInputStream(), "UTF-8")) {
            char[] buf = new char[4096];
            for (int n; (n = r.read(buf)) > 0; ) {
                js("termData(" + id + "," + JSONObject.quote(new String(buf, 0, n)) + ")");
                Thread.sleep(16);
            }
        } catch (Exception ignored) {
        }
        if (terms.remove(id, p)) js("termExit(" + id + ")");
    }

    @JavascriptInterface
    public void closeTerm(int id) {
        Process p = terms.remove(id);
        if (p != null) p.destroy();
    }

    @JavascriptInterface
    public void runArgs(String name, String json) {
        cwd = file(name).getParentFile();
        List<String> args = new ArrayList<>(Arrays.asList("-u", "-X", "utf8", file(name).getPath()));
        try {
            JSONArray extra = new JSONArray(json);
            for (int i = 0; i < extra.length(); i++) args.add(extra.getString(i));
        } catch (org.json.JSONException ignored) {
        }
        launch(args);
    }
    boolean started;
    String exporting;
    File cwd;
    volatile Process helper;
    final ExecutorService helperInput = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        keepWatch.run();
        projects = new File(getFilesDir(), "projects");
        projects.mkdirs();
        if (projects.list().length == 0) {
            save("main.py", getPreferences(0).getString("code", "print('Hello')\n"));
        }
        makeWeb();
    }

    volatile boolean unpacked;

    void makeWeb() {
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.setWebChromeClient(new WebChromeClient());
        web.addJavascriptInterface(this, "Py");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String url) {
                if (!started) new Thread(() -> unpack()).start();
                else if (unpacked) {
                    // The screen was rebuilt after a crash
                    js("ready()");
                    Process p = proc;
                    if (p != null && p.isAlive()) js("running(true)");
                    js("toast('The screen crashed and was reloaded')");
                }
                started = true;
            }

            // Without this, a crash in the WebView's own process closes the whole app
            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                if (v != web) return true;
                // Their screens are lost, so end the terminal sessions
                for (Integer id : terms.keySet()) closeTerm(id);
                ((android.view.ViewGroup) v.getParent()).removeView(v);
                v.destroy();
                makeWeb();
                return true;
            }
        });
        setContentView(web);
        web.loadUrl("file:///android_asset/web/index.html");
    }

    // Save the last keystrokes and cursor position when leaving the app
    @Override
    protected void onPause() {
        web.evaluateJavascript("if (typeof remember === 'function') { save(); remember(); }", null);
        super.onPause();
    }

    void js(String call) {
        runOnUiThread(() -> web.evaluateJavascript(call, null));
    }

    void print(String s) {
        js("out(" + JSONObject.quote(s) + ")");
    }

    File file(String name) {
        File f = new File(projects, name);
        return inside(f, projects) ? f : new File(projects, new File(name).getName());
    }

    void copyTree(File a, File b) throws IOException {
        if (a.isDirectory()) {
            b.mkdirs();
            File[] items = a.listFiles();
            if (items != null) for (File c : items) copyTree(c, new File(b, c.getName()));
        } else try (InputStream in = new FileInputStream(a); OutputStream out = new FileOutputStream(b)) {
            copy(in, out);
        }
    }

    void wipe(File f) {
        File[] items = java.nio.file.Files.isSymbolicLink(f.toPath()) ? null : f.listFiles();
        if (items != null) for (File c : items) wipe(c);
        f.delete();
    }

    @JavascriptInterface
    public boolean duplicate(String from, String to) {
        if (file(to).exists()) return false;
        try {
            copyTree(file(from), file(to));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @JavascriptInterface
    public void remove(String name) {
        if (!inside(file(name), projects)) return;
        wipe(file(name));
        for (String k : links().getAll().keySet())
            if (k.equals(name) || k.startsWith(name + "/")) links().edit().remove(k).apply();
    }

    @JavascriptInterface
    public void copyText(String text) {
        ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                .setPrimaryClip(android.content.ClipData.newPlainText("MPyIDE", text));
    }

    @JavascriptInterface
    public String pasteText() {
        android.content.ClipData clip = ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return "";
        CharSequence text = clip.getItemAt(0).coerceToText(this);
        return text == null ? "" : text.toString();
    }

    @JavascriptInterface
    public void listPackages() {
        File[] wheels = new File(getFilesDir(), "python/lib/python3.14/ensurepip/_bundled")
                .listFiles((d, n) -> n.startsWith("pip-") && n.endsWith(".whl"));
        if (wheels == null || wheels.length == 0) return;
        String pip = wheels[0].getPath() + "/pip";
        new Thread(() -> {
            try {
                ProcessBuilder pb = python(Arrays.asList(pip, "list", "--format=json", "--disable-pip-version-check"));
                pb.redirectErrorStream(true);
                Process p = pb.start();
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                copy(p.getInputStream(), out);
                js("packages(" + JSONObject.quote(out.toString("UTF-8")) + ")");
            } catch (IOException e) {
                js("toast('Could not list packages')");
            }
        }).start();
    }

    boolean inside(File f, File folder) {
        try {
            return f.getCanonicalPath().startsWith(folder.getCanonicalPath() + File.separator);
        } catch (IOException e) {
            return false;
        }
    }

    void walk(File folder, String prefix, List<String> found) {
        File[] items = folder.listFiles();
        if (items == null) return;
        for (File f : items) {
            if (f.getName().startsWith(".") || f.getName().equals("__pycache__")) continue;
            if (f.isDirectory()) walk(f, prefix + f.getName() + "/", found);
            else found.add(prefix + f.getName());
        }
    }

    @JavascriptInterface
    public String list() {
        List<String> names = new ArrayList<>();
        walk(projects, "", names);
        if (names.isEmpty()) {
            save("main.py", "");
            names.add("main.py");
        }
        Collections.sort(names);
        return new JSONArray(names).toString();
    }

    @JavascriptInterface
    public String read(String name) {
        try (InputStream in = new FileInputStream(file(name))) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) bytes.write(buf, 0, n);
            return bytes.toString("UTF-8");
        } catch (IOException e) {
            return "";
        }
    }

    @JavascriptInterface
    public boolean save(String name, String text) {
        if (!same(file(name), text)) writeBack(name, text);
        return store(file(name), text);
    }

    // The Save button: also retries the linked phone file
    @JavascriptInterface
    public boolean saveNow(String name, String text) {
        boolean phone = writeBack(name, text);
        return store(file(name), text) && phone;
    }

    // Writes a temporary file first, then swaps it in, so a kill cannot leave half a file
    boolean store(File f, String text) {
        File temp = null;
        try {
            File target = f.getCanonicalFile();
            target.getParentFile().mkdirs();
            temp = File.createTempFile(".save", ".tmp", target.getParentFile());
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(text.getBytes("UTF-8"));
                out.getFD().sync();
            }
            if (target.exists())
                java.nio.file.Files.setPosixFilePermissions(temp.toPath(),
                        java.nio.file.Files.getPosixFilePermissions(target.toPath()));
            java.nio.file.Files.move(temp.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (IOException e) {
            if (temp != null) temp.delete();
            print("Could not save: " + e + "\n");
            return false;
        }
    }

    @JavascriptInterface
    public boolean rename(String from, String to) {
        File target = file(to);
        if (target.exists()) return false;
        target.getParentFile().mkdirs();
        if (!file(from).renameTo(target)) return false;
        for (java.util.Map.Entry<String, ?> e : links().getAll().entrySet()) {
            String k = e.getKey();
            if (k.equals(from) || k.startsWith(from + "/"))
                links().edit().remove(k).putString(to + k.substring(from.length()), (String) e.getValue()).apply();
        }
        return true;
    }

    void folderNames(File folder, String prefix, List<String> found) {
        File[] items = folder.listFiles();
        if (items == null) return;
        for (File f : items) {
            if (!f.isDirectory() || f.getName().startsWith(".") || f.getName().equals("__pycache__")) continue;
            found.add(prefix + f.getName());
            folderNames(f, prefix + f.getName() + "/", found);
        }
    }

    @JavascriptInterface
    public String folders() {
        List<String> names = new ArrayList<>();
        folderNames(projects, "", names);
        return new JSONArray(names).toString();
    }

    @JavascriptInterface
    public boolean mkdir(String name) {
        return file(name).mkdirs();
    }

    @JavascriptInterface
    public boolean rmdir(String name) {
        File dir = file(name);
        File cache = new File(dir, "__pycache__");
        File[] old = cache.listFiles();
        if (old != null) for (File c : old) c.delete();
        cache.delete();
        File[] temps = dir.listFiles((d, n) -> n.startsWith(".save") && n.endsWith(".tmp"));
        if (temps != null) for (File t : temps) t.delete();
        return inside(dir, projects) && dir.delete();
    }

    @JavascriptInterface
    public void del(String name) {
        links().edit().remove(name).apply();
        File f = file(name);
        f.delete();
        for (File d = f.getParentFile(); inside(d, projects); d = d.getParentFile()) {
            File cache = new File(d, "__pycache__");
            File[] old = cache.listFiles();
            if (old != null) for (File c : old) c.delete();
            cache.delete();
        }
    }

    @JavascriptInterface
    public void run(String name) {
        cwd = file(name).getParentFile();
        launch(Arrays.asList("-u", "-X", "utf8", file(name).getPath()));
    }

    @JavascriptInterface
    public void pip(String action, String packages) {
        File[] wheels = new File(getFilesDir(), "python/lib/python3.14/ensurepip/_bundled")
                .listFiles((d, n) -> n.startsWith("pip-") && n.endsWith(".whl"));
        if (wheels == null || wheels.length == 0) {
            print("pip was not found\n");
            return;
        }
        List<String> args = new ArrayList<>(Arrays.asList("-u", "-X", "utf8",
                wheels[0].getPath() + "/pip", action, "--disable-pip-version-check"));
        if (action.equals("install")) Collections.addAll(args, "--prefer-binary", "--progress-bar", "off");
        if (action.equals("uninstall")) args.add("-y");
        if (!packages.isEmpty()) Collections.addAll(args, packages.split("\\s+"));
        launch(args);
    }

    // Android's trusted certificates, in the form Python can read (for HTTPS)
    String certificates() {
        File pem = new File(getFilesDir(), "cacert.pem");
        try (Writer w = new FileWriter(pem)) {
            KeyStore store = KeyStore.getInstance("AndroidCAStore");
            store.load(null);
            for (String alias : Collections.list(store.aliases())) {
                if (!alias.startsWith("system:")) continue;
                w.write("-----BEGIN CERTIFICATE-----\n"
                        + Base64.encodeToString(store.getCertificate(alias).getEncoded(), Base64.DEFAULT)
                        + "-----END CERTIFICATE-----\n");
            }
        } catch (Exception e) {
            print("Certificate problem: " + e + "\n");
        }
        return pem.getPath();
    }

    ProcessBuilder python(List<String> args) {
        String libs = getApplicationInfo().nativeLibraryDir;
        List<String> command = new ArrayList<>(args);
        command.add(0, libs + "/libpyrun.so");
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.environment().put("PYTHONHOME", new File(getFilesDir(), "python").getPath());
        pb.environment().put("LD_LIBRARY_PATH", libs);
        pb.environment().put("HOME", getFilesDir().getPath());
        pb.environment().put("TMPDIR", getCacheDir().getPath());
        // MPyIDE's own turtle comes before the standard one, which needs tkinter
        pb.environment().put("PYTHONPATH", new File(getFilesDir(), "ide/turtlelib").getPath());
        pb.environment().put("PYIDE_ROOT", projects.getPath());
        pb.directory(projects);
        return pb;
    }

    @JavascriptInterface
    public void ask(String request) {
        helperInput.execute(() -> {
            try {
                if (helper == null || !helper.isAlive()) startHelper();
                helper.getOutputStream().write((request + "\n").getBytes("UTF-8"));
                helper.getOutputStream().flush();
            } catch (IOException e) {
                helper = null;
            }
        });
    }

    void startHelper() throws IOException {
        File ide = new File(getFilesDir(), "ide");
        ProcessBuilder pb = python(Arrays.asList("-u", "-X", "utf8", new File(ide, "helper.py").getPath()));
        pb.environment().put("PYTHONPATH", ide.getPath());
        Process p = pb.start();
        helper = p;
        new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"))) {
                for (String line; (line = r.readLine()) != null; ) js("reply(" + line + ")");
            } catch (IOException ignored) {
            }
        }).start();
    }

    android.content.SharedPreferences links() {
        return getSharedPreferences("links", MODE_PRIVATE);
    }

    // Writes a changed file back to the phone file it was opened from
    boolean writeBack(String name, String text) {
        String link = links().getString(name, null);
        if (link == null) return true;
        try (OutputStream out = getContentResolver().openOutputStream(Uri.parse(link), "wt")) {
            out.write(text.getBytes("UTF-8"));
            return true;
        } catch (Exception e) {
            js("toast('Could not save to the phone file')");
            return false;
        }
    }

    boolean same(File f, String text) {
        try {
            return f.isFile() && Arrays.equals(java.nio.file.Files.readAllBytes(f.toPath()), text.getBytes("UTF-8"));
        } catch (IOException e) {
            return false;
        }
    }

    @JavascriptInterface
    public void openPhone() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("*/*");
        pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        runOnUiThread(() -> startActivityForResult(pick, 4));
    }

    void launch(List<String> args) {
        stop();
        try {
            ProcessBuilder pb = python(args);
            pb.environment().put("SSL_CERT_FILE", certificates());
            pb.redirectErrorStream(true);
            pb.directory(cwd);
            Process p = pb.start();
            proc = p;
            js("running(true)");
            new Thread(() -> output(p)).start();
        } catch (IOException e) {
            print("Could not run: " + e + "\n");
        }
    }

    void output(Process p) {
        try (Reader r = new InputStreamReader(p.getInputStream(), "UTF-8")) {
            char[] buf = new char[4096];
            for (int n; (n = r.read(buf)) > 0; ) {
                if (proc != p) return;
                print(new String(buf, 0, n));
                Thread.sleep(30);
            }
            int exit = p.waitFor();
            if (proc == p) {
                print("\n[finished, exit code " + exit + "]\n");
                js("running(false)");
            }
        } catch (Exception e) {
            if (proc == p) print("\n[" + e + "]\n");
        }
    }

    @JavascriptInterface
    public void send(String text) {
        Process p = proc;
        if (p == null) return;
        try {
            p.getOutputStream().write((text + "\n").getBytes("UTF-8"));
            p.getOutputStream().flush();
            print(text + "\n");
        } catch (IOException e) {
            print("[no program is waiting for input]\n");
        }
    }

    @JavascriptInterface
    public void repl() {
        cwd = projects;
        launch(Arrays.asList("-u", "-X", "utf8", "-i"));
    }

    static final String PTY = "import os,pty,select,fcntl,termios,struct,sys\n"
            + "def size(c,r): fcntl.ioctl(fd,termios.TIOCSWINSZ,struct.pack('4H',r,c,0,0))\n"
            + "pid,fd=pty.fork()\n"
            + "if pid==0: os.execv(sys.argv[3],['sh','-i'])\n"
            + "size(int(sys.argv[1]),int(sys.argv[2]))\n"
            + "try:\n"
            + "    while True:\n"
            + "        for r in select.select([fd,0],[],[])[0]:\n"
            + "            data=os.read(r,4096)\n"
            + "            if not data: raise OSError\n"
            + "            if r==0 and data[:1]==b'\\0': size(*map(int,data[1:].split()))\n"
            + "            else: os.write(fd if r==0 else 1,data)\n"
            + "except OSError: pass\n";

    // A real shell on a pseudo-terminal, bridged by Python's pty module
    @JavascriptInterface
    public void term(int id, int cols, int rows) {
        try {
            String exe = getApplicationInfo().nativeLibraryDir + "/libpyrun.so";
            StringBuilder rc = new StringBuilder("PS1='$ '\npython() { '" + exe + "' \"$@\"; }\n");
            File[] wheels = new File(getFilesDir(), "python/lib/python3.14/ensurepip/_bundled")
                    .listFiles((d, n) -> n.startsWith("pip-") && n.endsWith(".whl"));
            if (wheels != null && wheels.length > 0)
                rc.append("pip() { python '" + wheels[0].getPath() + "/pip' \"$@\"; }\n");
            File profile = new File(getFilesDir(), "shrc");
            try (OutputStream out = new FileOutputStream(profile)) {
                out.write(rc.toString().getBytes("UTF-8"));
            }
            ProcessBuilder pb = python(Arrays.asList("-u", "-c", PTY,
                    String.valueOf(cols), String.valueOf(rows), "/system/bin/sh"));
            pb.environment().put("SSL_CERT_FILE", certificates());
            pb.environment().put("TERM", "xterm-256color");
            pb.environment().put("ENV", profile.getPath());
            pb.environment().put("HOME", projects.getPath());
            pb.directory(projects);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            terms.put(id, p);
            new Thread(() -> stream(id, p)).start();
        } catch (IOException e) {
            js("toast('Could not open the terminal')");
        }
    }

    // Raw keystrokes for the terminal
    @JavascriptInterface
    public void type(int id, String data) {
        Process p = terms.get(id);
        if (p == null) return;
        try {
            p.getOutputStream().write(data.getBytes("UTF-8"));
            p.getOutputStream().flush();
        } catch (IOException ignored) {
        }
    }

    @JavascriptInterface
    public void debug(String name, String lines) {
        cwd = file(name).getParentFile();
        launch(Arrays.asList("-u", "-X", "utf8", new File(getFilesDir(), "ide/debug.py").getPath(),
                file(name).getPath(), lines));
    }

    @JavascriptInterface
    public void command(String text) {
        Process p = proc;
        if (p == null) return;
        try {
            p.getOutputStream().write((text + "\n").getBytes("UTF-8"));
            p.getOutputStream().flush();
        } catch (IOException e) {
            print("[the program has ended]\n");
        }
    }

    @JavascriptInterface
    public void importFile() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("*/*");
        runOnUiThread(() -> startActivityForResult(pick, 1));
    }

    @JavascriptInterface
    public void exportFile(String name) {
        exporting = name;
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        create.addCategory(Intent.CATEGORY_OPENABLE);
        create.setType("application/octet-stream");
        create.putExtra(Intent.EXTRA_TITLE, name);
        runOnUiThread(() -> startActivityForResult(create, 2));
    }

    byte[] picture;

    @JavascriptInterface
    public void savePicture(String png) {
        picture = Base64.decode(png, Base64.DEFAULT);
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        create.addCategory(Intent.CATEGORY_OPENABLE);
        create.setType("image/png");
        create.putExtra(Intent.EXTRA_TITLE, "turtle.png");
        runOnUiThread(() -> startActivityForResult(create, 5));
    }

    @JavascriptInterface
    public void exportProject(String name) {
        int slash = name.indexOf('/');
        exporting = slash < 0 ? "" : name.substring(0, slash);
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        create.addCategory(Intent.CATEGORY_OPENABLE);
        create.setType("application/zip");
        create.putExtra(Intent.EXTRA_TITLE, (slash < 0 ? "workspace" : exporting) + ".zip");
        runOnUiThread(() -> startActivityForResult(create, 3));
    }

    String importZip(Uri uri, String zipName) throws IOException {
        String base = zipName.substring(0, zipName.length() - 4);
        if (base.isEmpty() || base.startsWith(".")) base = "project";
        String folder = base;
        for (int i = 2; new File(projects, folder).exists(); i++) folder = base + "_" + i;
        File target = new File(projects, folder);
        target.mkdirs();
        try (ZipInputStream zip = new ZipInputStream(getContentResolver().openInputStream(uri))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                File f = new File(target, e.getName());
                if (e.isDirectory() || !inside(f, target)) continue;
                f.getParentFile().mkdirs();
                try (OutputStream out = new FileOutputStream(f)) {
                    copy(zip, out);
                }
            }
        }
        List<String> found = new ArrayList<>();
        walk(target, folder + "/", found);
        Collections.sort(found);
        for (String f : found) if (f.endsWith("/main.py")) return f;
        return found.isEmpty() ? null : found.get(0);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (result != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        try {
            if (request == 4) {
                String name = "opened.py";
                try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        int column = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                        if (column >= 0) name = new File(c.getString(column)).getName();
                    }
                }
                if (name.toLowerCase().endsWith(".zip")) {
                    String first = importZip(uri, name);
                    if (first != null) js("openFile(" + JSONObject.quote(first) + ")");
                    return;
                }
                String free = null;
                for (java.util.Map.Entry<String, ?> e : links().getAll().entrySet())
                    if (uri.toString().equals(e.getValue())) free = e.getKey();
                if (free == null) {
                    free = name;
                    for (int i = 2; file(free).exists(); i++) free = i + "_" + name;
                }
                try (InputStream in = getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(file(free))) {
                    copy(in, out);
                }
                try {
                    getContentResolver().takePersistableUriPermission(uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    links().edit().putString(free, uri.toString()).apply();
                } catch (SecurityException e) {
                    js("toast('Opened as a copy: this file cannot be written')");
                }
                js("reload(" + JSONObject.quote(free) + ")");
            } else if (request == 1) {
                String name = "imported.py";
                try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        int column = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                        if (column >= 0) name = c.getString(column);
                    }
                }
                name = new File(name).getName();
                if (name.toLowerCase().endsWith(".zip")) {
                    String first = importZip(uri, name);
                    if (first != null) js("openFile(" + JSONObject.quote(first) + ")");
                    return;
                }
                String free = name;
                for (int i = 2; file(free).exists(); i++) free = i + "_" + name;
                try (InputStream in = getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(file(free))) {
                    copy(in, out);
                }
                js("openFile(" + JSONObject.quote(free) + ")");
            } else if (request == 3 && exporting != null) {
                File folder = new File(projects, exporting);
                List<String> found = new ArrayList<>();
                walk(folder, "", found);
                try (ZipOutputStream zip = new ZipOutputStream(getContentResolver().openOutputStream(uri, "wt"))) {
                    for (String n : found) {
                        zip.putNextEntry(new ZipEntry(n));
                        try (InputStream in = new FileInputStream(new File(folder, n))) {
                            copy(in, zip);
                        }
                        zip.closeEntry();
                    }
                }
                print("Exported ZIP\n");
            } else if (request == 5 && picture != null) {
                try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    out.write(picture);
                }
                js("toast('Image saved')");
            } else if (exporting != null) {
                try (InputStream in = new FileInputStream(file(exporting));
                     OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    copy(in, out);
                }
                print("Exported " + exporting + "\n");
            }
        } catch (Exception e) {
            print("File problem: " + e + "\n");
        }
    }

    void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
    }

    @JavascriptInterface
    public void stop() {
        js("running(false)");
        Process p = proc;
        proc = null;
        if (p != null && p.isAlive()) {
            p.destroy();
            print("\n[stopped]\n");
        }
    }

    void unpack() {
        try {
            extract("stdlib.zip", "python/lib/python3.14", "stdlib-3.14.11");
            // A new marker after every install, so updated helper files are unpacked
            long installed = getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime;
            extract("libs.zip", "ide", "ide-" + installed);
            unpacked = true;
            js("ready()");
        } catch (IOException | android.content.pm.PackageManager.NameNotFoundException e) {
            print("Setup failed: " + e + "\n");
        }
    }

    void extract(String asset, String folder, String marker) throws IOException {
        File done = new File(getFilesDir(), marker);
        if (done.exists()) return;
        File target = new File(getFilesDir(), folder);
        try (ZipInputStream zip = new ZipInputStream(getAssets().open(asset))) {
            byte[] buf = new byte[65536];
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                if (e.isDirectory()) continue;
                File f = new File(target, e.getName());
                f.getParentFile().mkdirs();
                try (OutputStream o = new FileOutputStream(f)) {
                    for (int n; (n = zip.read(buf)) > 0; ) o.write(buf, 0, n);
                }
            }
        }
        done.createNewFile();
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("back()", handled -> {
            // Leave running code and terminals alive
            if (!"true".equals(handled)) moveTaskToBack(true);
        });
    }

    @Override
    protected void onDestroy() {
        ticker.removeCallbacks(keepWatch);
        stopService(new Intent(this, KeepAliveService.class));
        for (Process p : terms.values()) p.destroy();
        stop();
        if (helper != null) helper.destroy();
        helperInput.shutdown();
        super.onDestroy();
    }
}
