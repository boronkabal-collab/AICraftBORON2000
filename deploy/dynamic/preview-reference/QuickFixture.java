package aicraft.dynamic;

import com.watermelon0117.aicraft.dynamic.ModuleScope;

/** Shared test lifecycle only. The caller supplies independent live-world checks. */
public final class QuickFixture {
 private QuickFixture() {}
 public static void run(ModuleScope scope, QuickGameplayProbe probe, Runnable setup,
                        int settleTicks, Runnable outcome, int cleanupTicks, Runnable cleanup) {
  if (!probe.active()) return;
  if(settleTicks<0 || cleanupTicks<0 || settleTicks+cleanupTicks>1200)
   throw new IllegalArgumentException("Fixture exceeds bounded measurement window");
  scope.later(1,()->{
   try {
    FixtureSupport.liveActor(scope);
    setup.run();
    probe.afterAcceptedAction(120,settleTicks,()->{
     try {
      FixtureSupport.liveActor(scope);
      outcome.run();
      scope.later(Math.max(1,cleanupTicks),()->{
       try { FixtureSupport.liveActor(scope); cleanup.run(); probe.finish(); }
       catch(Throwable error){probe.fail(error);}
      });
     } catch(Throwable error){probe.fail(error);}
    });
   } catch(Throwable error){probe.fail(error);}
  });
 }
}
