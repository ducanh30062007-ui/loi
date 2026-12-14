package com.example;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.Outline;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * MainActivity của ứng dụng Máy Ảnh Mini (Simple Camera).
 * Sử dụng ngôn ngữ Java thuần, giao diện XML và thư viện CameraX.
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "MayAnhMini";
    private static final String PHOTO_FILENAME_FORMAT = "yyyyMMdd_HHmmss";

    // Các thành phần giao diện chính
    private PreviewView previewView;
    private View shutterFlashOverlay;
    private ImageButton btnFlash;
    private TextView tvFlashStatus;
    private TextView tvCameraLens;
    private FrameLayout btnViewLastPhoto;
    private ImageView ivLastPhotoThumb;
    private ImageButton btnCapture;
    private ImageButton btnSwitchCamera;

    // Giao diện xin quyền Camera
    private LinearLayout permissionOverlay;
    private Button btnGrantPermission;

    // Giao diện xem lại ảnh vừa chụp
    private View photoPreviewOverlay;
    private ImageView ivFullPreview;
    private ImageButton btnClosePreview;
    private Button btnPreviewDone;
    private Button btnOpenInGallery;

    // Đối tượng CameraX
    @Nullable
    private ProcessCameraProvider cameraProvider;
    @Nullable
    private Camera camera;
    @Nullable
    private ImageCapture imageCapture;

    // Trạng thái hiện tại của camera
    private int lensFacing = CameraSelector.LENS_FACING_BACK;
    private boolean isFlashEnabled = false;
    private boolean isCapturing = false;
    private boolean hasRequestedPermissionOnce = false;

    // Đường dẫn Uri của bức ảnh vừa chụp gần nhất
    @Nullable
    private Uri lastCapturedPhotoUri;

    // Luồng nền để đọc ảnh thu nhỏ/ảnh xem trước mà không gây giật màn hình
    private ExecutorService imageExecutor;

    // Bộ xử lý kết quả xin quyền Camera và bộ nhớ (Android 9 trở xuống)
    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestMultiplePermissions(),
                    result -> {
                        hasRequestedPermissionOnce = true;
                        if (hasRequiredPermissions()) {
                            permissionOverlay.setVisibility(View.GONE);
                            startCamera();
                        } else {
                            showPermissionOverlay();
                        }
                    }
            );

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);

        // Đặt icon thanh trạng thái và thanh điều hướng màu trắng trên nền đen
        WindowInsetsControllerCompat insetsController =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        insetsController.setAppearanceLightStatusBars(false);
        insetsController.setAppearanceLightNavigationBars(false);

        imageExecutor = Executors.newSingleThreadExecutor();

        bindViews();
        applyWindowInsets();
        setupListeners();
        setupBackNavigation();

        // Kiểm tra quyền khi mở ứng dụng
        if (hasRequiredPermissions()) {
            permissionOverlay.setVisibility(View.GONE);
            startCamera();
        } else {
            showPermissionOverlay();
            requestRequiredPermissions();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Nếu người dùng vừa vào Cài đặt để cấp quyền rồi quay lại ứng dụng
        if (permissionOverlay.getVisibility() == View.VISIBLE && hasRequiredPermissions()) {
            permissionOverlay.setVisibility(View.GONE);
            startCamera();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (imageExecutor != null && !imageExecutor.isShutdown()) {
            imageExecutor.shutdown();
        }
    }

    /**
     * Ánh xạ các View từ file activity_main.xml.
     */
    private void bindViews() {
        previewView = findViewById(R.id.previewView);
        shutterFlashOverlay = findViewById(R.id.shutterFlashOverlay);
        btnFlash = findViewById(R.id.btnFlash);
        tvFlashStatus = findViewById(R.id.tvFlashStatus);
        tvCameraLens = findViewById(R.id.tvCameraLens);
        btnViewLastPhoto = findViewById(R.id.btnViewLastPhoto);
        ivLastPhotoThumb = findViewById(R.id.ivLastPhotoThumb);
        btnCapture = findViewById(R.id.btnCapture);
        btnSwitchCamera = findViewById(R.id.btnSwitchCamera);

        permissionOverlay = findViewById(R.id.permissionOverlay);
        btnGrantPermission = findViewById(R.id.btnGrantPermission);

        photoPreviewOverlay = findViewById(R.id.photoPreviewOverlay);
        ivFullPreview = findViewById(R.id.ivFullPreview);
        btnClosePreview = findViewById(R.id.btnClosePreview);
        btnPreviewDone = findViewById(R.id.btnPreviewDone);
        btnOpenInGallery = findViewById(R.id.btnOpenInGallery);

        // Bo góc ảnh thu nhỏ nằm gọn bên trong khung viền trắng
        ivLastPhotoThumb.setClipToOutline(true);
        ivLastPhotoThumb.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                float radiusPx = 10f * getResources().getDisplayMetrics().density;
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
            }
        });
    }

    /**
     * Xử lý khoảng đệm (WindowInsets) để giao diện không bị che bởi tai thỏ hoặc thanh điều hướng.
     */
    private void applyWindowInsets() {
        View rootLayout = findViewById(R.id.rootLayout);
        View topControlsBar = findViewById(R.id.topControlsBar);
        View bottomControlsBar = findViewById(R.id.bottomControlsBar);
        View previewTopBar = findViewById(R.id.previewTopBar);
        View previewBottomBar = findViewById(R.id.previewBottomBar);

        final int topBarInitialTop = topControlsBar.getPaddingTop();
        final int bottomBarInitialBottom = bottomControlsBar.getPaddingBottom();
        final int previewTopInitialTop = previewTopBar.getPaddingTop();
        final int previewBottomInitialBottom = previewBottomBar.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout, (v, windowInsets) -> {
            Insets systemBars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());

            topControlsBar.setPadding(
                    topControlsBar.getPaddingLeft(),
                    topBarInitialTop + systemBars.top,
                    topControlsBar.getPaddingRight(),
                    topControlsBar.getPaddingBottom()
            );

            bottomControlsBar.setPadding(
                    bottomControlsBar.getPaddingLeft(),
                    bottomControlsBar.getPaddingTop(),
                    bottomControlsBar.getPaddingRight(),
                    bottomBarInitialBottom + systemBars.bottom
            );

            previewTopBar.setPadding(
                    previewTopBar.getPaddingLeft(),
                    previewTopInitialTop + systemBars.top,
                    previewTopBar.getPaddingRight(),
                    previewTopBar.getPaddingBottom()
            );

            previewBottomBar.setPadding(
                    previewBottomBar.getPaddingLeft(),
                    previewBottomBar.getPaddingTop(),
                    previewBottomBar.getPaddingRight(),
                    previewBottomInitialBottom + systemBars.bottom
            );

            return windowInsets;
        });
    }

    /**
     * Gắn sự kiện click cho các nút trên giao diện.
     */
    private void setupListeners() {
        btnCapture.setOnClickListener(v -> takePhoto());
        btnSwitchCamera.setOnClickListener(v -> switchCamera());
        btnFlash.setOnClickListener(v -> toggleFlash());
        tvFlashStatus.setOnClickListener(v -> toggleFlash());
        btnViewLastPhoto.setOnClickListener(v -> openLastPhotoPreview());

        btnClosePreview.setOnClickListener(v -> closePhotoPreview());
        btnPreviewDone.setOnClickListener(v -> closePhotoPreview());
        btnOpenInGallery.setOnClickListener(v -> openLastPhotoInGallery());

        btnGrantPermission.setOnClickListener(v -> {
            if (hasRequestedPermissionOnce
                    && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
                openAppSettings();
            } else {
                requestRequiredPermissions();
            }
        });
    }

    /**
     * Khi đang mở màn hình xem lại ảnh, nhấn nút Back sẽ đóng màn hình xem ảnh thay vì thoát app.
     */
    private void setupBackNavigation() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (photoPreviewOverlay.getVisibility() == View.VISIBLE) {
                    closePhotoPreview();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });
    }

    // =========================================================================
    // PHẦN 1: XỬ LÝ QUYỀN CAMERA VÀ BỘ NHỚ THEO PHIÊN BẢN ANDROID
    // =========================================================================

    private String[] getRequiredPermissions() {
        List<String> permissions = new ArrayList<>();
        permissions.add(Manifest.permission.CAMERA);

        // Android 9 (API 28) trở xuống cần WRITE_EXTERNAL_STORAGE để lưu vào MediaStore.
        // Từ Android 10 (API 29) trở lên dùng Scoped Storage nên không cần quyền này.
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            permissions.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        return permissions.toArray(new String[0]);
    }

    private boolean hasRequiredPermissions() {
        for (String permission : getRequiredPermissions()) {
            if (ContextCompat.checkSelfPermission(this, permission)
                    != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    private void requestRequiredPermissions() {
        permissionLauncher.launch(getRequiredPermissions());
    }

    private void showPermissionOverlay() {
        permissionOverlay.setVisibility(View.VISIBLE);
        boolean permanentlyDenied = hasRequestedPermissionOnce
                && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA);
        btnGrantPermission.setText(permanentlyDenied
                ? R.string.btn_open_settings
                : R.string.btn_grant_permission);
    }

    private void openAppSettings() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.fromParts("package", getPackageName(), null));
        startActivity(intent);
    }

    // =========================================================================
    // PHẦN 2: KHỞI TẠO VÀ GẮN CAMERAX
    // =========================================================================

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> cameraProviderFuture =
                ProcessCameraProvider.getInstance(this);

        cameraProviderFuture.addListener(() -> {
            try {
                cameraProvider = cameraProviderFuture.get();
                bindCameraUseCases();
            } catch (ExecutionException | InterruptedException e) {
                Log.e(TAG, "Lỗi khi lấy CameraProvider", e);
                Toast.makeText(
                        this,
                        getString(R.string.msg_camera_init_error, e.getMessage()),
                        Toast.LENGTH_LONG
                ).show();
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void bindCameraUseCases() {
        if (cameraProvider == null) {
            return;
        }

        // Tạo CameraSelector theo ống kính hiện tại (trước hoặc sau)
        CameraSelector cameraSelector = new CameraSelector.Builder()
                .requireLensFacing(lensFacing)
                .build();

        try {
            // Kiểm tra thiết bị có camera đang chọn không; nếu không, tự động thử camera còn lại
            if (!cameraProvider.hasCamera(cameraSelector)) {
                int fallbackLens = (lensFacing == CameraSelector.LENS_FACING_BACK)
                        ? CameraSelector.LENS_FACING_FRONT
                        : CameraSelector.LENS_FACING_BACK;
                CameraSelector fallbackSelector = new CameraSelector.Builder()
                        .requireLensFacing(fallbackLens)
                        .build();
                if (cameraProvider.hasCamera(fallbackSelector)) {
                    lensFacing = fallbackLens;
                    cameraSelector = fallbackSelector;
                }
            }

            // 1. UseCase xem trước hình ảnh trực tiếp
            Preview preview = new Preview.Builder().build();
            preview.setSurfaceProvider(previewView.getSurfaceProvider());

            // 2. UseCase chụp ảnh chất lượng thực tế
            imageCapture = new ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setFlashMode(isFlashEnabled
                            ? ImageCapture.FLASH_MODE_ON
                            : ImageCapture.FLASH_MODE_OFF)
                    .build();

            // Hủy các liên kết cũ trước khi gắn lại
            cameraProvider.unbindAll();
            camera = cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageCapture);

            // Cập nhật giao diện Flash và nhãn Camera sau khi gắn thành công
            updateCameraIndicators();

        } catch (Exception e) {
            Log.e(TAG, "Không thể gắn CameraX vào vòng đời Activity", e);
            Toast.makeText(
                    this,
                    getString(R.string.msg_camera_init_error, e.getMessage()),
                    Toast.LENGTH_LONG
            ).show();
        }
    }

    // =========================================================================
    // PHẦN 3: CHỤP ẢNH THẬT VÀ LƯU VÀO THƯ VIỆN ẢNH (MEDIASTORE)
    // =========================================================================

    private void takePhoto() {
        if (imageCapture == null || isCapturing) {
            return;
        }

        isCapturing = true;
        btnCapture.setEnabled(false);
        playShutterFlashAnimation();

        // Tạo tên file theo ngày giờ hiện tại để không bao giờ bị trùng
        String timestamp = new SimpleDateFormat(PHOTO_FILENAME_FORMAT, Locale.US)
                .format(new Date());
        String fileName = "MayAnhMini_" + timestamp + ".jpg";

        // Chuẩn bị thông tin lưu ảnh vào Thư viện (MediaStore)
        ContentValues contentValues = new ContentValues();
        contentValues.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
        contentValues.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            contentValues.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MayAnhMini");
        }

        ImageCapture.OutputFileOptions outputOptions = new ImageCapture.OutputFileOptions.Builder(
                getContentResolver(),
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                contentValues
        ).build();

        // Thực hiện chụp ảnh
        imageCapture.takePicture(
                outputOptions,
                ContextCompat.getMainExecutor(this),
                new ImageCapture.OnImageSavedCallback() {
                    @Override
                    public void onImageSaved(
                            @NonNull ImageCapture.OutputFileResults outputFileResults) {
                        isCapturing = false;
                        btnCapture.setEnabled(true);

                        Uri savedUri = outputFileResults.getSavedUri();
                        if (savedUri != null) {
                            lastCapturedPhotoUri = savedUri;
                            loadThumbnailIntoButton(savedUri);
                        }

                        Toast.makeText(
                                MainActivity.this,
                                R.string.msg_photo_saved,
                                Toast.LENGTH_SHORT
                        ).show();
                    }

                    @Override
                    public void onError(@NonNull ImageCaptureException exception) {
                        isCapturing = false;
                        btnCapture.setEnabled(true);
                        Log.e(TAG, "Chụp ảnh thất bại", exception);
                        Toast.makeText(
                                MainActivity.this,
                                getString(R.string.msg_photo_error, exception.getMessage()),
                                Toast.LENGTH_LONG
                        ).show();
                    }
                }
        );
    }

    private void playShutterFlashAnimation() {
        shutterFlashOverlay.setVisibility(View.VISIBLE);
        shutterFlashOverlay.setAlpha(0.75f);
        shutterFlashOverlay.animate()
                .alpha(0f)
                .setDuration(140)
                .withEndAction(() -> shutterFlashOverlay.setVisibility(View.GONE))
                .start();
    }

    // =========================================================================
    // PHẦN 4: BẬT/TẮT ĐÈN FLASH VÀ CHUYỂN ĐỔI CAMERA TRƯỚC/SAU
    // =========================================================================

    private void toggleFlash() {
        if (camera == null || !camera.getCameraInfo().hasFlashUnit()) {
            Toast.makeText(this, R.string.msg_flash_not_supported, Toast.LENGTH_SHORT).show();
            return;
        }

        isFlashEnabled = !isFlashEnabled;
        if (imageCapture != null) {
            imageCapture.setFlashMode(isFlashEnabled
                    ? ImageCapture.FLASH_MODE_ON
                    : ImageCapture.FLASH_MODE_OFF);
        }
        updateFlashUi(true);
    }

    private void switchCamera() {
        if (cameraProvider == null) {
            return;
        }

        int targetLensFacing = (lensFacing == CameraSelector.LENS_FACING_BACK)
                ? CameraSelector.LENS_FACING_FRONT
                : CameraSelector.LENS_FACING_BACK;

        CameraSelector targetSelector = new CameraSelector.Builder()
                .requireLensFacing(targetLensFacing)
                .build();

        try {
            if (!cameraProvider.hasCamera(targetSelector)) {
                Toast.makeText(this, R.string.msg_switch_camera_unavailable, Toast.LENGTH_SHORT)
                        .show();
                return;
            }
        } catch (Exception e) {
            Log.e(TAG, "Lỗi khi kiểm tra camera", e);
            return;
        }

        // Hiệu ứng xoay nhẹ nút chuyển camera
        btnSwitchCamera.animate()
                .rotationBy(180f)
                .setDuration(240)
                .start();

        lensFacing = targetLensFacing;

        // Tắt Flash khi chuyển sang camera trước
        if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
            isFlashEnabled = false;
        }

        bindCameraUseCases();
    }

    private void updateCameraIndicators() {
        tvCameraLens.setText(lensFacing == CameraSelector.LENS_FACING_BACK
                ? R.string.camera_back
                : R.string.camera_front);

        boolean hasFlash = camera != null && camera.getCameraInfo().hasFlashUnit();
        if (!hasFlash) {
            isFlashEnabled = false;
            if (imageCapture != null) {
                imageCapture.setFlashMode(ImageCapture.FLASH_MODE_OFF);
            }
        }
        updateFlashUi(hasFlash);
    }

    private void updateFlashUi(boolean hasFlash) {
        if (!hasFlash) {
            btnFlash.setImageResource(R.drawable.ic_flash_off);
            btnFlash.setAlpha(0.45f);
            btnFlash.clearColorFilter();
            tvFlashStatus.setText(R.string.flash_unavailable);
            tvFlashStatus.setAlpha(0.6f);
            return;
        }

        btnFlash.setAlpha(1.0f);
        tvFlashStatus.setAlpha(1.0f);

        if (isFlashEnabled) {
            btnFlash.setImageResource(R.drawable.ic_flash_on);
            btnFlash.setColorFilter(ContextCompat.getColor(this, R.color.camera_flash_active));
            tvFlashStatus.setText(R.string.flash_on);
        } else {
            btnFlash.setImageResource(R.drawable.ic_flash_off);
            btnFlash.clearColorFilter();
            tvFlashStatus.setText(R.string.flash_off);
        }
    }

    // =========================================================================
    // PHẦN 5: XEM LẠI ẢNH VỪA CHỤP (TRONG ỨNG DỤNG VÀ MỞ TRONG THƯ VIỆN)
    // =========================================================================

    private void loadThumbnailIntoButton(@NonNull Uri photoUri) {
        imageExecutor.execute(() -> {
            Bitmap thumbnail = decodeSampledBitmap(photoUri, 256);
            if (thumbnail != null) {
                runOnUiThread(() -> {
                    ivLastPhotoThumb.setPadding(0, 0, 0, 0);
                    ivLastPhotoThumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    ivLastPhotoThumb.setImageBitmap(thumbnail);
                });
            }
        });
    }

    private void openLastPhotoPreview() {
        if (lastCapturedPhotoUri == null) {
            Toast.makeText(this, R.string.msg_no_photo_yet, Toast.LENGTH_SHORT).show();
            return;
        }

        final Uri uriToShow = lastCapturedPhotoUri;
        photoPreviewOverlay.setVisibility(View.VISIBLE);

        imageExecutor.execute(() -> {
            Bitmap fullBitmap = decodeSampledBitmap(uriToShow, 1600);
            if (fullBitmap != null) {
                runOnUiThread(() -> ivFullPreview.setImageBitmap(fullBitmap));
            }
        });
    }

    private void closePhotoPreview() {
        photoPreviewOverlay.setVisibility(View.GONE);
    }

    private void openLastPhotoInGallery() {
        if (lastCapturedPhotoUri == null) {
            return;
        }

        Intent galleryIntent = new Intent(Intent.ACTION_VIEW);
        galleryIntent.setDataAndType(lastCapturedPhotoUri, "image/*");
        galleryIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        try {
            startActivity(galleryIntent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.msg_open_gallery_error, Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * Đọc ảnh từ Uri với kích thước vừa đủ để tránh tràn bộ nhớ RAM trên điện thoại.
     */
    @Nullable
    private Bitmap decodeSampledBitmap(@NonNull Uri uri, int maxDimension) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ImageDecoder.Source source = ImageDecoder.createSource(getContentResolver(), uri);
                return ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
                    int width = info.getSize().getWidth();
                    int height = info.getSize().getHeight();
                    int largestSide = Math.max(width, height);
                    if (largestSide > maxDimension) {
                        float scale = (float) maxDimension / largestSide;
                        decoder.setTargetSize(
                                Math.max(1, Math.round(width * scale)),
                                Math.max(1, Math.round(height * scale))
                        );
                    }
                });
            } else {
                BitmapFactory.Options boundsOptions = new BitmapFactory.Options();
                boundsOptions.inJustDecodeBounds = true;
                try (InputStream boundsStream = getContentResolver().openInputStream(uri)) {
                    if (boundsStream == null) {
                        return null;
                    }
                    BitmapFactory.decodeStream(boundsStream, null, boundsOptions);
                }

                int inSampleSize = 1;
                int largestSide = Math.max(boundsOptions.outWidth, boundsOptions.outHeight);
                while (largestSide / inSampleSize > maxDimension) {
                    inSampleSize *= 2;
                }

                BitmapFactory.Options decodeOptions = new BitmapFactory.Options();
                decodeOptions.inSampleSize = inSampleSize;
                try (InputStream decodeStream = getContentResolver().openInputStream(uri)) {
                    if (decodeStream == null) {
                        return null;
                    }
                    return BitmapFactory.decodeStream(decodeStream, null, decodeOptions);
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "Không thể đọc ảnh từ Uri: " + uri, e);
            return null;
        }
    }
}
