package gay.nullby.carriername;

interface IShellRunnerService {
    void destroy() = 16777114;
    int getUid() = 1;
    String runInstrumentation(String action, int subId, String nameBase64) = 2;
}
