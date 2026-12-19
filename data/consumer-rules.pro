# WorkManager 持久化类名，并通过双参数构造器反射创建任务；升级后旧任务仍需可解析。
-keep,allowoptimization class com.asterfall.accountbook.data.backup.CopySyncWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
