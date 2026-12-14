package io.github.kurofunways.orbit;

// Only accessible through the service connection supplied by Shizuku.
interface IOrbit {
    void destroy() = 16777114;
    int[] processUids() = 1;
    boolean stopApp(String packageName, int expectedUid, boolean backgroundOnly) = 2;
    String processState(int uid) = 3;
}
