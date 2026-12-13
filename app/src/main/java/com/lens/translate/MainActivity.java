package com.lens.translate;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.nl.languageid.LanguageIdentification;
import com.google.mlkit.nl.languageid.LanguageIdentifier;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.IOException;

public class MainActivity extends AppCompatActivity {
    private PreviewView preview;
    private TextView tvResult;
    private EditText etInput;
    private ImageCapture imageCapture;
    private TextRecognizer recognizer;
    private LanguageIdentifier identifier;
    private ActivityResultLauncher<String> permLauncher;
    private ActivityResultLauncher<String> pickLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        preview = findViewById(R.id.preview);
        tvResult = findViewById(R.id.tvResult);
        etInput = findViewById(R.id.etInput);
        recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        identifier = LanguageIdentification.getClient();

        permLauncher = registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (granted) startCamera();
            else Toast.makeText(this, "الكاميرا مطلوبة للترجمة المباشرة", Toast.LENGTH_LONG).show();
        });

        pickLauncher = registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
            if (uri == null) return;
            try {
                recognize(InputImage.fromFilePath(this, uri), null);
            } catch (IOException e) {
                tvResult.setText("تعذر فتح الصورة");
            }
        });

        findViewById(R.id.btnCapture).setOnClickListener(v -> capture());
        findViewById(R.id.btnGallery).setOnClickListener(v -> pickLauncher.launch("image/*"));
        findViewById(R.id.btnText).setOnClickListener(v -> handleText(etInput.getText().toString().trim()));

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            startCamera();
        else
            permLauncher.launch(Manifest.permission.CAMERA);
    }

    private void startCamera() {
        final ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                ProcessCameraProvider provider = future.get();
                Preview pv = new Preview.Builder().build();
                pv.setSurfaceProvider(preview.getSurfaceProvider());
                imageCapture = new ImageCapture.Builder().build();
                provider.unbindAll();
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, imageCapture);
            } catch (Exception e) {
                tvResult.setText("خطأ في الكاميرا: " + e.getMessage());
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void capture() {
        if (imageCapture == null) {
            Toast.makeText(this, "الكاميرا غير جاهزة", Toast.LENGTH_SHORT).show();
            return;
        }
        tvResult.setText("جارٍ قراءة النص...");
        imageCapture.takePicture(ContextCompat.getMainExecutor(this), new ImageCapture.OnImageCapturedCallback() {
            @SuppressLint("UnsafeOptInUsageError")
            @Override
            public void onCaptureSuccess(@NonNull ImageProxy image) {
                android.media.Image media = image.getImage();
                if (media == null) {
                    image.close();
                    return;
                }
                InputImage input = InputImage.fromMediaImage(media, image.getImageInfo().getRotationDegrees());
                recognize(input, image);
            }

            @Override
            public void onError(@NonNull ImageCaptureException exception) {
                tvResult.setText("فشل الالتقاط: " + exception.getMessage());
            }
        });
    }

    private void recognize(InputImage input, final ImageProxy toClose) {
        tvResult.setText("جارٍ قراءة النص...");
        recognizer.process(input)
                .addOnSuccessListener(result -> {
                    if (toClose != null) toClose.close();
                    handleText(result.getText().trim());
                })
                .addOnFailureListener(e -> {
                    if (toClose != null) toClose.close();
                    tvResult.setText("فشلت القراءة: " + e.getMessage());
                });
    }

    private void handleText(final String text) {
        if (text.isEmpty()) {
            tvResult.setText("لم أجد نصًا");
            return;
        }
        identifier.identifyLanguage(text)
                .addOnSuccessListener(code -> {
                    final String src = "und".equals(code)
                            ? TranslateLanguage.ENGLISH
                            : TranslateLanguage.fromLanguageTag(code);
                    if (src == null) {
                        tvResult.setText("اللغة غير مدعومة: " + code + "\n\n" + text);
                        return;
                    }
                    if (src.equals(TranslateLanguage.ARABIC)) {
                        tvResult.setText("النص عربي أصلًا:\n\n" + text);
                        return;
                    }
                    translate(text, src);
                })
                .addOnFailureListener(e -> tvResult.setText("فشل تحديد اللغة: " + e.getMessage()));
    }

    private void translate(final String text, final String src) {
        final Translator translator = Translation.getClient(new TranslatorOptions.Builder()
                .setSourceLanguage(src)
                .setTargetLanguage(TranslateLanguage.ARABIC)
                .build());
        tvResult.setText("جارٍ تحميل نموذج اللغة (مرة واحدة فقط)...");
        translator.downloadModelIfNeeded(new DownloadConditions.Builder().build())
                .addOnSuccessListener(v -> translator.translate(text)
                        .addOnSuccessListener(out ->
                                tvResult.setText(out + "\n\n— الأصل (" + src + "):\n" + text))
                        .addOnFailureListener(e -> tvResult.setText("فشلت الترجمة: " + e.getMessage()))
                        .addOnCompleteListener(t -> translator.close()))
                .addOnFailureListener(e -> {
                    tvResult.setText("فشل تحميل النموذج، تأكد من الإنترنت: " + e.getMessage());
                    translator.close();
                });
    }

    @Override
    protected void onDestroy() {
        recognizer.close();
        identifier.close();
        super.onDestroy();
    }
}
