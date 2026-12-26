package dev.mannion.filmroll;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Camera;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@SuppressWarnings("deprecation")
public class MainActivity extends Activity implements TextureView.SurfaceTextureListener {
    private static final int PAPER = 0xfff4eee1, MUTED = 0xffbab1a0, BG = 0xff191a17;
    private static final int PANEL = 0xff272820, STROKE = 0xff595748, ACCENT = 0xffedc16d, INK = 0xff221909;
    private static final int CAMERA_PERMISSION = 8;
    private static final int MAX_PHOTO_PIXELS = 9_000_000;
    private final FilmStock[] stocks = FilmStock.values();
    private final ExecutorService lab = Executors.newSingleThreadExecutor();
    private TextureView finder;
    private ImageView print;
    private TextView overlay, status, note, mode;
    private Button switchCamera, shutter, retake;
    private Button[] stockButtons;
    private Camera camera;
    private Camera.Size previewSize;
    private int cameraId = -1, backId = -1, frontId = -1, stockIndex;
    private int generation;
    private boolean active, busy, previewReady, destroyed;
    private byte[] negative;
    private boolean savingToGallery;
    private record RetainedFrame(byte[] jpeg, int stockIndex, int cameraId) {}

    @Override public void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        stockIndex = Math.min(stocks.length - 1, Math.max(0, getPreferences(MODE_PRIVATE).getInt("stock", 0)));
        ui();
        Camera.CameraInfo info = new Camera.CameraInfo();
        for (int i = 0; i < Camera.getNumberOfCameras(); i++) {
            Camera.getCameraInfo(i, info);
            if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK && backId < 0) backId = i;
            if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT && frontId < 0) frontId = i;
        }
        cameraId = backId >= 0 ? backId : frontId;
        // Retain the JPEG outside the saved-state Bundle so large photos never go through Binder.
        if (getLastNonConfigurationInstance() instanceof RetainedFrame frame) {
            negative = frame.jpeg();
            stockIndex = frame.stockIndex();
            cameraId = frame.cameraId();
            renderReview();
        }
        sync();
    }

    @Override public Object onRetainNonConfigurationInstance() {
        // An explicit gallery write owns its frame until it completes. Do not offer to save it twice.
        return negative != null && !savingToGallery ? new RetainedFrame(negative, stockIndex, cameraId) : null;
    }

    private void ui() {
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackgroundColor(BG);
        sheet.setPadding(dp(16), dp(6), dp(16), dp(8));
        setContentView(sheet);

        LinearLayout header = row();
        LinearLayout nameplate = new LinearLayout(this);
        nameplate.setOrientation(LinearLayout.VERTICAL);
        TextView name = text("Film Roll", 30, PAPER);
        name.setTypeface(Typeface.create("serif", Typeface.BOLD));
        nameplate.addView(name);
        TextView edition = text("OFFLINE CAMERA  /  v" + BuildConfig.VERSION_NAME, 11, ACCENT);
        edition.setLetterSpacing(.08f);
        nameplate.addView(edition);
        header.addView(nameplate, new LinearLayout.LayoutParams(0, -2, 1f));
        switchCamera = button("Flip", () -> {
            closeCamera(); cameraId = cameraId == backId ? frontId : backId; openCamera();
        });
        switchCamera.setContentDescription("Flip camera");
        header.addView(switchCamera, new LinearLayout.LayoutParams(dp(74), dp(48)));
        sheet.addView(header, lp(-1, -2, 0, 8));

        FrameLayout matte = new FrameLayout(this);
        matte.setBackground(shape(PANEL, 17, STROKE));
        matte.setClipToOutline(true);
        finder = new TextureView(this);
        finder.setSurfaceTextureListener(this);
        matte.addView(finder, new FrameLayout.LayoutParams(-1, -1));
        print = new ImageView(this);
        print.setScaleType(ImageView.ScaleType.FIT_CENTER);
        print.setContentDescription("Developed photo preview");
        print.setBackgroundColor(PANEL);
        print.setVisibility(View.GONE);
        matte.addView(print, new FrameLayout.LayoutParams(-1, -1));
        overlay = text("Opening camera…", 15, PAPER);
        overlay.setGravity(Gravity.CENTER);
        overlay.setPadding(dp(20), 0, dp(20), 0);
        overlay.setBackgroundColor(PANEL);
        overlay.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        matte.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        sheet.addView(matte, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout caption = row();
        mode = text("01 / VIEWFINDER", 11, ACCENT);
        mode.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        caption.addView(mode, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView labTag = text("FILM LAB", 11, MUTED);
        labTag.setTypeface(Typeface.MONOSPACE);
        caption.addView(labTag);
        sheet.addView(caption, lp(-1, -2, 9, 1));
        note = text("", 13, PAPER);
        note.setSingleLine(true);
        note.setEllipsize(TextUtils.TruncateAt.END);
        sheet.addView(note, lp(-1, -2, 0, 4));

        HorizontalScrollView stockShelf = new HorizontalScrollView(this);
        stockShelf.setHorizontalScrollBarEnabled(false);
        LinearLayout options = row();
        stockButtons = new Button[stocks.length];
        for (int i = 0; i < stocks.length; i++) {
            final int choice = i;
            Button stock = button(stocks[i].label, () -> {
                if (stockIndex == choice) return;
                stockIndex = choice;
                getPreferences(MODE_PRIVATE).edit().putInt("stock", choice).apply();
                sync();
                if (negative != null) renderReview();
            });
            stock.setTextSize(12);
            LinearLayout.LayoutParams spec = new LinearLayout.LayoutParams(-2, dp(48));
            if (i < stocks.length - 1) spec.rightMargin = dp(6);
            options.addView(stock, spec);
            stockButtons[i] = stock;
        }
        stockShelf.addView(options);
        sheet.addView(stockShelf, lp(-1, dp(48), 0, 2));

        status = text("", 12, MUTED);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setMaxLines(2);
        sheet.addView(status, lp(-1, dp(35), 0, 1));
        LinearLayout actions = row();
        retake = button("Retake", this::discard);
        actions.addView(retake, new LinearLayout.LayoutParams(dp(91), dp(54)));
        ((LinearLayout.LayoutParams) retake.getLayoutParams()).rightMargin = dp(8);
        shutter = button("Take photo", this::primary);
        actions.addView(shutter, new LinearLayout.LayoutParams(0, dp(54), 1f));
        sheet.addView(actions);
    }

    private void sync() {
        boolean review = negative != null;
        mode.setText(review ? "02 / DARKROOM" : "01 / VIEWFINDER");
        note.setText(stocks[stockIndex].note);
        retake.setVisibility(review ? View.VISIBLE : View.GONE);
        retake.setEnabled(!busy);
        switchCamera.setEnabled(!busy && !review && previewReady && backId >= 0 && frontId >= 0);
        shutter.setText(review ? "Save to gallery" : !permitted() ? "Allow camera" : camera == null && cameraId >= 0 ? "Retry camera" : "Take photo");
        shutter.setEnabled(!busy && (review || !permitted() || cameraId >= 0));
        dress(shutter, true);
        for (int i = 0; i < stocks.length; i++) {
            Button chip = stockButtons[i];
            chip.setEnabled(!busy);
            chip.setSelected(i == stockIndex);
            dress(chip, i == stockIndex);
        }
    }

    private boolean permitted() { return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED; }

    private void primary() {
        if (busy) return;
        if (negative != null) { save(); return; }
        if (!permitted()) { requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION); return; }
        if (camera == null || !previewReady) { openCamera(); return; }
        capture();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(request, permissions, grantResults);
        if (request == CAMERA_PERMISSION) {
            if (permitted()) openCamera();
            else {
                message("Camera permission is needed. You can also enable it in Android Settings.");
                sync();
            }
        }
    }

    @Override protected void onResume() { super.onResume(); active = true; openCamera(); }
    @Override protected void onPause() {
        active = false;
        boolean taking = busy && negative == null;
        closeCamera();
        if (taking) { busy = false; sync(); }
        super.onPause();
    }
    @Override protected void onDestroy() { destroyed = true; lab.shutdown(); super.onDestroy(); }
    @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int w, int h) { openCamera(); }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int w, int h) { scaleFinder(); }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) { closeCamera(); return true; }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) { }

    private void openCamera() {
        if (!active || negative != null || camera != null || !finder.isAvailable()) { sync(); return; }
        if (!permitted()) { showOverlay("Allow camera access to load the viewfinder."); sync(); return; }
        if (cameraId < 0) { showOverlay("No camera is available on this device."); sync(); return; }
        try {
            camera = Camera.open(cameraId);
            Camera.CameraInfo info = new Camera.CameraInfo();
            Camera.getCameraInfo(cameraId, info);
            int displayAngle = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT ? (360 - info.orientation) % 360 : info.orientation;
            camera.setDisplayOrientation(displayAngle);
            Camera.Parameters params = camera.getParameters();
            Camera.Size picture = pickPicture(params.getSupportedPictureSizes());
            if (picture != null) {
                params.setPictureSize(picture.width, picture.height);
                Camera.Size preview = pickPreview(params.getSupportedPreviewSizes(), picture);
                if (preview != null) params.setPreviewSize(preview.width, preview.height);
            }
            params.setRotation(info.orientation);
            params.setJpegQuality(94);
            List<String> focus = params.getSupportedFocusModes();
            if (focus != null && focus.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            }
            camera.setParameters(params);
            previewSize = camera.getParameters().getPreviewSize();
            camera.setPreviewTexture(finder.getSurfaceTexture());
            camera.setErrorCallback((error, failedCamera) -> {
                if (camera != failedCamera) return;
                closeCamera(); busy = false;
                showOverlay("Camera stopped. Tap Retry camera."); sync();
            });
            camera.startPreview();
            previewReady = true;
            scaleFinder();
            overlay.setVisibility(View.GONE);
            if (status.length() == 0) message("The film look is applied after you take the photo.");
        } catch (RuntimeException | IOException error) {
            closeCamera();
            showOverlay("Camera unavailable. Close other camera apps and try again.");
        }
        sync();
    }

    private Camera.Size pickPicture(List<Camera.Size> sizes) {
        if (sizes == null || sizes.isEmpty()) return null;
        Camera.Size smallest = sizes.get(0), best = null;
        for (Camera.Size size : sizes) {
            if (pixels(size) < pixels(smallest)) smallest = size;
            if (pixels(size) <= MAX_PHOTO_PIXELS && (best == null || pixels(size) > pixels(best))) best = size;
        }
        return best == null ? smallest : best;
    }

    private Camera.Size pickPreview(List<Camera.Size> sizes, Camera.Size picture) {
        if (sizes == null || sizes.isEmpty()) return null;
        double aspect = (double) picture.width / picture.height;
        Camera.Size best = sizes.get(0);
        double cost = Double.POSITIVE_INFINITY;
        for (Camera.Size size : sizes) {
            double penalty = 10 * Math.abs(aspect - (double) size.width / size.height)
                    + Math.abs(Math.log((double) size.width / 960));
            if (penalty < cost) { best = size; cost = penalty; }
        }
        return best;
    }

    private static long pixels(Camera.Size size) { return (long) size.width * size.height; }

    private void scaleFinder() {
        if (previewSize == null || finder.getWidth() == 0 || finder.getHeight() == 0) return;
        float ratio = (float) Math.min(previewSize.width, previewSize.height) / Math.max(previewSize.width, previewSize.height);
        float w = finder.getWidth(), h = finder.getHeight();
        float scaleX = Math.min(1f, h * ratio / w), scaleY = Math.min(1f, w / (h * ratio));
        Matrix matrix = new Matrix(); matrix.setScale(scaleX, scaleY, w / 2f, h / 2f);
        finder.setTransform(matrix);
    }

    private void closeCamera() {
        generation++;
        previewReady = false;
        if (camera != null) {
            try { camera.setErrorCallback(null); camera.stopPreview(); }
            catch (RuntimeException ignored) { }
            finally { camera.release(); camera = null; }
        }
    }

    private void capture() {
        int token = generation;
        busy = true; message("Taking photo…"); sync();
        try {
            camera.takePicture(null, null, (jpeg, capturedCamera) -> {
                if (token != generation || destroyed || camera != capturedCamera) return;
                closeCamera();
                if (jpeg == null || jpeg.length == 0) {
                    busy = false; message("No photo received. Please try again."); openCamera(); return;
                }
                negative = jpeg;
                renderReview();
            });
        } catch (RuntimeException error) {
            closeCamera(); busy = false; message("Couldn't take a photo. Try again."); openCamera();
        }
    }

    private void renderReview() {
        byte[] jpeg = negative;
        FilmStock look = stocks[stockIndex];
        busy = true; sync();
        message("Developing " + look.label + "…");
        if (print.getVisibility() != View.VISIBLE) showOverlay("Developing film…");
        lab.execute(() -> {
            try {
                Bitmap developed = develop(jpeg, look, 1200);
                runOnUiThread(() -> {
                    if (destroyed || negative != jpeg) { developed.recycle(); return; }
                    print.setImageBitmap(developed); print.setVisibility(View.VISIBLE);
                    overlay.setVisibility(View.GONE);
                    busy = false; message("Change the look, retake or save this photo."); sync();
                });
            } catch (IOException | RuntimeException | OutOfMemoryError error) {
                runOnUiThread(() -> {
                    if (destroyed || negative != jpeg) return;
                    discard(); message("Couldn't develop that frame. Take another photo.");
                });
            }
        });
    }

    private void discard() {
        negative = null; busy = false;
        print.setImageDrawable(null); print.setVisibility(View.GONE);
        message("The film look is applied after you take the photo.");
        openCamera(); sync();
    }

    private void save() {
        byte[] jpeg = negative;
        FilmStock look = stocks[stockIndex];
        savingToGallery = true;
        busy = true; message("Saving " + look.label + "…"); sync();
        lab.execute(() -> {
            boolean saved;
            try {
                Bitmap output = develop(jpeg, look, 0);
                try { writeGallery(output, look); } finally { output.recycle(); }
                saved = true;
            } catch (IOException | RuntimeException | OutOfMemoryError error) { saved = false; }
            final boolean success = saved;
            runOnUiThread(() -> {
                if (destroyed) return;
                savingToGallery = false;
                if (success) { discard(); message("Saved to gallery in Pictures / Film Roll."); }
                else { busy = false; message("Couldn't save. Check available storage and try again."); sync(); }
            });
        });
    }

    private static Bitmap develop(byte[] jpeg, FilmStock look, int limitEdge) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, options);
        if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException("Invalid JPEG");
        int orientation = new ExifInterface(new ByteArrayInputStream(jpeg))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        options.inJustDecodeBounds = false; options.inSampleSize = 1;
        while ((limitEdge > 0 && Math.max(options.outWidth, options.outHeight) / options.inSampleSize > limitEdge)
                || ((long) options.outWidth * options.outHeight / options.inSampleSize / options.inSampleSize > MAX_PHOTO_PIXELS)) {
            options.inSampleSize *= 2;
        }
        Bitmap source = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, options);
        if (source == null) throw new IOException("JPEG decode failed");
        Bitmap upright = source;
        try {
            Matrix matrix = new Matrix();
            switch (orientation) {
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: matrix.setScale(-1, 1); break;
                case ExifInterface.ORIENTATION_ROTATE_180: matrix.setRotate(180); break;
                case ExifInterface.ORIENTATION_FLIP_VERTICAL: matrix.setScale(1, -1); break;
                case ExifInterface.ORIENTATION_TRANSPOSE: matrix.setRotate(90); matrix.postScale(-1, 1); break;
                case ExifInterface.ORIENTATION_ROTATE_90: matrix.setRotate(90); break;
                case ExifInterface.ORIENTATION_TRANSVERSE: matrix.setRotate(-90); matrix.postScale(-1, 1); break;
                case ExifInterface.ORIENTATION_ROTATE_270: matrix.setRotate(-90); break;
                default: break;
            }
            if (!matrix.isIdentity()) upright = Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(), matrix, true);
            return look.develop(upright);
        } finally {
            if (upright != source) upright.recycle();
            source.recycle();
        }
    }

    private void writeGallery(Bitmap image, FilmStock look) throws IOException {
        ContentValues values = new ContentValues();
        String date = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date());
        values.put(MediaStore.Images.Media.DISPLAY_NAME, "FilmRoll_" + date + "_" + look.name() + ".jpg");
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Film Roll");
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("Gallery insert failed");
        boolean published = false;
        try {
            try (OutputStream stream = getContentResolver().openOutputStream(uri)) {
                if (stream == null || !image.compress(Bitmap.CompressFormat.JPEG, 94, stream)) throw new IOException("JPEG write failed");
            }
            values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0);
            if (getContentResolver().update(uri, values, null, null) != 1) throw new IOException("Gallery publish failed");
            published = true;
        } finally { if (!published) getContentResolver().delete(uri, null, null); }
    }

    private void showOverlay(String content) { overlay.setText(content); overlay.setVisibility(View.VISIBLE); }
    private void message(String content) { status.setText(content); }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private LinearLayout row() { LinearLayout l = new LinearLayout(this); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    private LinearLayout.LayoutParams lp(int w, int h, int top, int bottom) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w, h);
        l.topMargin = dp(top); l.bottomMargin = dp(bottom); return l;
    }
    private TextView text(String value, int size, int color) {
        TextView label = new TextView(this); label.setText(value); label.setTextSize(size); label.setTextColor(color); return label;
    }
    private Button button(String value, Runnable run) {
        Button button = new Button(this);
        button.setText(value); button.setAllCaps(false); button.setTextSize(14);
        button.setMinHeight(0); button.setMinimumHeight(0); button.setMinWidth(0); button.setMinimumWidth(0);
        button.setPadding(dp(12), 0, dp(12), 0); button.setStateListAnimator(null);
        button.setOnClickListener(view -> run.run()); dress(button, false); return button;
    }
    private void dress(Button button, boolean primary) {
        button.setTextColor(primary ? INK : PAPER);
        button.setBackground(shape(primary ? ACCENT : PANEL, 12, primary ? ACCENT : STROKE));
        button.setAlpha(button.isEnabled() ? 1f : .48f);
    }
    private GradientDrawable shape(int color, int radius, int border) {
        GradientDrawable shape = new GradientDrawable(); shape.setColor(color);
        shape.setCornerRadius(dp(radius)); shape.setStroke(dp(1), border); return shape;
    }
}
