package com.watermelon0117.aicraft.nativecode;
import net.minecraft.gametest.framework.*;
public final class NativeTestReporter implements TestReporter {
    private final String module;
    public NativeTestReporter(String module){this.module=module;}
    @Override public void onTestSuccess(GameTestInfo test){System.out.println("AICRAFT_NATIVE_TEST_PASS "+module);}
    @Override public void onTestFailed(GameTestInfo test){System.err.println("AICRAFT_NATIVE_TEST_FAIL "+module+" "+test.getError());}
    @Override public void finish(){}
}
