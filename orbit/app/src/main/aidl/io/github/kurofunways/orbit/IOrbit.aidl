package io.github.kurofunways.orbit;

// Only accessible through the service connection supplied by Shizuku.
interface IOrbit {
    void destroy() = 16777114;
    int[] processUids() = 1;
    boolean stopApp(String packageName, int expectedUid, boolean backgroundOnly) = 2;
    String applyAudioRoutes(in String[] packages, in int[] uids, in int[] ids, in int[] types, in String[] addresses) = 3;
    boolean clearAudioRoutes() = 4;
    String verifyAudioRoutes() = 5;
}
