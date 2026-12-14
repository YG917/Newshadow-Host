package newshadow.host;

import shadow.space.api.LaunchDecision;

/** A queued request already belongs to the SDK. Never resubmit it on a timer. */
final class LaunchFeedback {
    static String describe(LaunchDecision decision) {
        if (decision.isSubmitted()) return "启动请求已提交，等待应用打开";
        if (decision.isQueued()) return "已排队，维护结束后自动提交，无需重复启动";
        return switch (decision.getReason()) {
            case STOPPING -> "分身正在停止，请稍后再启动";
            case DELETING -> "分身正在删除，请刷新列表";
            case NOT_REGISTERED -> "分身未登记，请刷新列表";
            case SOURCE_PACKAGE_UNAVAILABLE -> "原应用不可用，请确认安装状态和可见性";
            case NO_LAUNCHER_ACTIVITY -> "原应用没有可用的启动入口";
            case VIRTUAL_UID_UNAVAILABLE -> "虚拟用户标识暂不可用，请检查分身配置";
            case STORAGE_UNAVAILABLE -> "存储不可用，请检查设备存储";
            case NO_FREE_SLOT -> "运行位置已满，请先停止其他分身";
            case PREPARE_FAILED -> "启动准备失败，请检查应用与设备是否兼容";
            case SUBMIT_FAILED -> "系统未接受启动请求";
            default -> "启动请求被拒绝（" + decision.getReason() + "）";
        };
    }

    private LaunchFeedback() { }
}
