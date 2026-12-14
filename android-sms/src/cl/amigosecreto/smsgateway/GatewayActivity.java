package cl.amigosecreto.smsgateway;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.telephony.SmsManager;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class GatewayActivity extends Activity {
    private static final String ENDPOINT = "https://amigo-secreto-handresh.netlify.app/api/sms";
    private static final String SMS_RESULT = "cl.amigosecreto.smsgateway.SMS_RESULT";
    private static final int REQUEST_SEND_SMS = 1;

    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private final ArrayBlockingQueue<Integer> outcomes = new ArrayBlockingQueue<>(1);
    private volatile String accessKey = "";
    private volatile String receivingClaim = "";
    private volatile boolean visible;
    private JSONObject pendingResult;
    private int requestCode;
    private EditText keyInput;
    private Button startButton;
    private Button stopButton;
    private TextView statusView;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (receivingClaim.equals(intent.getStringExtra("claim"))) outcomes.offer(getResultCode());
        }
    };

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, new IntentFilter(SMS_RESULT), Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(receiver, new IntentFilter(SMS_RESULT));
        }
        showControls();
        worker.scheduleWithFixedDelay(this::poll, 0, 4, TimeUnit.SECONDS);
    }

    private void showControls() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (24 * getResources().getDisplayMetrics().density);
        layout.setPadding(padding, padding, padding, padding);

        TextView title = new TextView(this);
        title.setText("Pasarela SMS de Amigo Secreto");
        title.setTextSize(22);
        layout.addView(title);

        TextView instructions = new TextView(this);
        instructions.setText("Usa la clave del Android y deja esta pantalla abierta mientras se envían los sobres.");
        layout.addView(instructions);

        keyInput = new EditText(this);
        keyInput.setHint("Clave del Android");
        keyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyInput.setSingleLine(true);
        keyInput.setSaveEnabled(false);
        layout.addView(keyInput);

        startButton = new Button(this);
        startButton.setText("Activar pasarela");
        startButton.setOnClickListener(view -> startGateway());
        layout.addView(startButton);

        stopButton = new Button(this);
        stopButton.setText("Pausar pasarela");
        stopButton.setEnabled(false);
        stopButton.setOnClickListener(view -> stopGateway("Pasarela pausada."));
        layout.addView(stopButton);

        statusView = new TextView(this);
        statusView.setText("Pasarela desactivada.");
        layout.addView(statusView);
        setContentView(layout);
    }

    private void startGateway() {
        String key = keyInput.getText().toString().trim();
        if (!key.matches("[A-Za-z0-9_-]{32,128}")) {
            statusView.setText("Ingresa la clave configurada para el Android.");
            return;
        }
        if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { Manifest.permission.SEND_SMS }, REQUEST_SEND_SMS);
            return;
        }
        accessKey = key;
        keyInput.setEnabled(false);
        startButton.setEnabled(false);
        stopButton.setEnabled(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        statusView.setText("Conectando con la cola de sobres…");
    }

    private void stopGateway(String message) {
        accessKey = "";
        keyInput.setEnabled(true);
        startButton.setEnabled(true);
        stopButton.setEnabled(false);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        statusView.setText(message);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == REQUEST_SEND_SMS && grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) {
            startGateway();
        } else if (request == REQUEST_SEND_SMS) {
            statusView.setText("Android necesita permiso para enviar SMS.");
        }
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
    }

    @Override protected void onStop() {
        visible = false;
        super.onStop();
    }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        unregisterReceiver(receiver);
        super.onDestroy();
    }

    private void showStatus(String message) {
        runOnUiThread(() -> {
            if (!isDestroyed() && !accessKey.isEmpty()) statusView.setText(message);
        });
    }

    private void poll() {
        String key = accessKey;
        if (key.isEmpty() || !visible) return;
        try {
            if (pendingResult != null) {
                post(key, pendingResult);
                pendingResult = null;
                showStatus("Resultado registrado.");
                return;
            }
            if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
                runOnUiThread(() -> stopGateway("El permiso de SMS fue retirado."));
                return;
            }
            JSONObject job = post(key, new JSONObject().put("action", "claim")).optJSONObject("job");
            if (job == null) {
                showStatus("Pasarela activa. Esperando sobres…");
                return;
            }
            String claim = job.getString("claim");
            String outcome = key.equals(accessKey) && visible ? send(job, claim) : "failed";
            pendingResult = new JSONObject().put("action", "complete")
                .put("batchId", job.getString("batchId")).put("claim", claim).put("status", outcome);
            post(key, pendingResult);
            pendingResult = null;
            showStatus("Resultado registrado: " + ("sent".equals(outcome) ? "SMS enviado." :
                "failed".equals(outcome) ? "falló el envío." : "envío sin confirmar."));
        } catch (HttpError error) {
            if (error.status == 401 || error.status == 403) {
                runOnUiThread(() -> stopGateway("La clave del Android no es válida."));
            } else if (error.status == 404 || error.status == 409) {
                pendingResult = null;
                showStatus("La reserva del SMS cambió. Consultando la cola…");
            } else {
                showStatus("La pasarela no está disponible. Reintentando conexión…");
            }
        } catch (Exception error) {
            showStatus("La conexión se interrumpió. Volviendo a consultar la cola…");
        }
    }

    private String send(JSONObject job, String claim) throws InterruptedException {
        showStatus("Enviando un sobre por SMS…");
        receivingClaim = claim;
        outcomes.clear();
        Intent intent = new Intent(SMS_RESULT).setPackage(getPackageName()).putExtra("claim", claim);
        PendingIntent callback = PendingIntent.getBroadcast(this, ++requestCode, intent,
            PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
        try {
            SmsManager manager = Build.VERSION.SDK_INT >= 31 ? getSystemService(SmsManager.class) : SmsManager.getDefault();
            String phone = job.optString("phone");
            String message = job.optString("message");
            if (manager == null || manager.divideMessage(message).size() != 1) return "failed";
            manager.sendTextMessage(phone, null, message, callback, null);
            Integer result = outcomes.poll(45, TimeUnit.SECONDS);
            if (result == null) return "unknown";
            switch (result) {
                case Activity.RESULT_OK: return "sent";
                case SmsManager.RESULT_ERROR_NO_SERVICE:
                case SmsManager.RESULT_ERROR_RADIO_OFF:
                case SmsManager.RESULT_ERROR_LIMIT_EXCEEDED: return "failed";
                default: return "unknown";
            }
        } catch (IllegalArgumentException | SecurityException | UnsupportedOperationException error) {
            return "failed";
        } finally {
            receivingClaim = "";
            callback.cancel();
        }
    }

    private static JSONObject post(String key, JSONObject body) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(ENDPOINT).openConnection();
        try {
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(10000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Authorization", "Bearer " + key);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setDoOutput(true);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int status = connection.getResponseCode();
            if (status != 200) throw new HttpError(status);
            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[1024];
                int read;
                while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
                return new JSONObject(output.toString("UTF-8"));
            }
        } finally {
            connection.disconnect();
        }
    }

    private static final class HttpError extends IOException {
        final int status;
        HttpError(int status) { this.status = status; }
    }
}
