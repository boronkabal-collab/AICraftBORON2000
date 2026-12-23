import sys,unittest,tempfile
from pathlib import Path
sys.path.insert(0,str(Path('deploy').resolve()))
from report_preflight import prepare_report_sources
class Reports(unittest.TestCase):
 def source(self,text):
  d=tempfile.TemporaryDirectory();self.addCleanup(d.cleanup);p=Path(d.name)/'Item.java';p.write_text(text);return p
 def test_missing_runtime_measurements(self):
  with self.assertRaisesRegex(ValueError,'assertion_results'):prepare_report_sources([self.source('new SharedRuntimeUpload(metadata, frames);')])
 def test_literal_note(self):
  with self.assertRaisesRegex(ValueError,'limitations'):prepare_report_sources([self.source('r.addProperty("limitations", "No human audio assessment");')])
 def test_legacy_note(self):
  with self.assertRaisesRegex(ValueError,'untyped'):prepare_report_sources([self.source('FixtureSupport.report(scope,dir,id,v,checks,error,"Not listened to");')])
 def test_canonical_helper(self):
  result=prepare_report_sources([self.source('ReportBuilder.runtime(id,target,v,uuid,contract);')]);self.assertEqual(result[-1].name,'ReportBuilder.java')
 def test_unrelated_module(self):
  p=self.source('class Admin {}');self.assertEqual(prepare_report_sources([p]),[p])
class JavaBuilder(unittest.TestCase):
 def test_builder_with_real_jvm(self):
  import os,subprocess
  from build_dynamic_module import JAVA_HOME,PROJECT
  cp=os.pathsep.join((PROJECT/'build/dynamic-module-classpath.txt').read_text().splitlines())
  helper=Path(__file__).parent/'dynamic/preview-reference/ReportBuilder.java'
  with tempfile.TemporaryDirectory() as d:
   source=Path(d)/'ReportProbe.java'
   source.write_text('''import aicraft.dynamic.ReportBuilder;
import com.google.gson.*;
public class ReportProbe {
 public static void main(String[] args) {
  JsonObject r=ReportBuilder.server("0123456789abcdef01234567","item:minecraft:air","v1");
  if (!r.get("status").getAsString().equals("not_run")) throw new AssertionError();
  try { ReportBuilder.finish(r,null); throw new AssertionError("empty passed"); }
  catch (IllegalStateException expected) {}
  r.getAsJsonArray("checks").add("measured height");
  ReportBuilder.measure(r,"height",new JsonPrimitive(3));
  ReportBuilder.optionalNote(r,"No human audio assessment");
  if (!ReportBuilder.finish(r,null).get("status").getAsString().equals("passed")) throw new AssertionError();
  try { ReportBuilder.measure(r,"height",new JsonPrimitive(4)); throw new AssertionError("duplicate"); }
  catch (IllegalArgumentException expected) {}
  try { ReportBuilder.measure(r,"nan",new JsonPrimitive(Double.NaN)); throw new AssertionError("nan"); }
  catch (IllegalArgumentException expected) {}
  ReportBuilder.missingMandatory(r,"missing lift");
  if (!ReportBuilder.finish(r,null).get("status").getAsString().equals("failed")) throw new AssertionError();
 }
}''',encoding='utf-8')
   javac=JAVA_HOME/('bin/javac.exe' if os.name=='nt' else 'bin/javac')
   java=JAVA_HOME/('bin/java.exe' if os.name=='nt' else 'bin/java')
   subprocess.run([str(javac),'--release','21','-cp',cp,'-d',d,str(helper),str(source)],check=True,capture_output=True)
   subprocess.run([str(java),'-cp',d+os.pathsep+cp,'ReportProbe'],check=True,capture_output=True)
if __name__=='__main__':unittest.main()

