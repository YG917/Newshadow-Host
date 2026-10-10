package newshadow.host;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.util.Locale;
import shadow.space.ShadowSpace;
import shadow.space.api.LogUploadCallback;
import shadow.space.api.LogUploadProgress;
import shadow.space.api.LogUploadResult;
import shadow.space.api.LogUploadTask;

/** Test Host UI only. Compression, credentials and transport are owned by the SDK. */
final class LogUploadController {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WeakReference<LogUploadController> visible = new WeakReference<>(null);
    private static LogUploadTask task;
    private static long generation;
    private static String state = "点击上传当前设备日志。";
    private final Button upload;
    private final TextView status;

    LogUploadController(Activity activity, LinearLayout parent) {
        LinearLayout row=new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        upload=new Button(activity); upload.setText("上传日志");
        row.addView(upload,new LinearLayout.LayoutParams(0,-2,1));
        parent.addView(row);
        status=new TextView(activity);status.setTextIsSelectable(true);
        parent.addView(status);
        upload.setOnClickListener(v -> startUpload());
        render();
    }
    void attach() { visible=new WeakReference<>(this); render(); }
    void detach() { if (visible.get()==this) visible.clear(); }
    private static void publish(String text) {
        state=text;
        LogUploadController controller=visible.get();
        if (controller!=null) controller.render();
    }
    private void render() {
        boolean busy=task!=null&&!task.isDone();
        upload.setEnabled(!busy);status.setText(state);
    }
    private void startUpload() {
        if (task != null && !task.isDone()) return;
        final long request = ++generation;
        publish("正在上传日志…");
        try {
            task = ShadowSpace.uploadLogs(new LogUploadCallback() {
                @Override public void onProgress(LogUploadProgress progress) {
                    MAIN.post(() -> { if (request == generation) publish(progressText(progress)); });
                }
                @Override public void onFinished(LogUploadResult result) {
                    MAIN.post(() -> { if (request == generation) publish(resultText(result)); });
                }
            });
            render();
        } catch (IllegalArgumentException | IllegalStateException failure) {
            publish("暂时无法上传，请稍后重试。");
        }
    }
    private static String progressText(LogUploadProgress p) {
        if(p.stage==LogUploadProgress.Stage.ARCHIVING)
            return "正在加密打包："+p.files+" 个文件，已读取 "+mib(p.completedBytes)+" MiB";
        return "正在上传："+mib(p.completedBytes)+" / "+mib(p.totalBytes)+" MiB";
    }
    private static String resultText(LogUploadResult r) {
        if (r.status == LogUploadResult.Status.UPLOADED && "PAN_REVIEW_PENDING".equals(r.code))
            return "日志已上传网盘，暂不可下载（审核状态：" + r.reviewStatus + "）。"
                    + (r.partial ? "部分证据缺失。" : "");
        if (r.status == LogUploadResult.Status.UPLOADED)
            return r.partial ? "日志已上传，部分证据缺失。" : "日志上传完成。";
        if ("PAN_COMPLETION_UNKNOWN".equals(r.code)) return "上传结果未确认，密文已保留，请先到网盘核对。";
        if (r.status == LogUploadResult.Status.CANCELLED) return "上传已取消。";
        return "上传失败：" + r.code;
    }
    private static String mib(long bytes) {return String.format(Locale.ROOT,"%.1f",Math.max(0,bytes)/1048576.0);}
}
