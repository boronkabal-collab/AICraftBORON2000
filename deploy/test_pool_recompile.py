"""Use a temporary Java 21 SDK fixture. No candidate class is ever loaded."""
import io
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import engineering_visual_wiring as wiring
import pool_recompile as verifier
import report_preflight


JAVAC = shutil.which('javac')
MAIN = """package aicraft.dynamic;
public record Main(int radius) {
    public static final class Paint {}
    public int amount() { return ReportBuilder.value()+radius; }
}
"""
REVIEW = """package aicraft.dynamic;
public class ReportBuilder { public static int value() { return 7; } }
"""
SCENE = """package aicraft.dynamic;
import com.watermelon0117.aicraft.dynamic.client.*;
public class Scene {
    public static void install(ClientModuleScope scope) { TimelinePreview.install(scope); }
}
"""
PREVIEW = """package aicraft.dynamic;
import com.watermelon0117.aicraft.dynamic.client.*;
public class TimelinePreview { public static void install(ClientModuleScope scope) {} }
"""


def pack(entries):
    dest = io.BytesIO()
    with zipfile.ZipFile(dest, 'w', zipfile.ZIP_DEFLATED) as z:
        for key,data in entries.items():
            z.writestr(key,data)
    return dest.getvalue()


@unittest.skipUnless(JAVAC,'Java 21 compiler required')
class RecompileTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        manager = tempfile.TemporaryDirectory(prefix='recompile tests ')
        cls.addClassCleanup(manager.cleanup)
        cls.root = Path(manager.name)
        cls.sdk = cls.root/'sdk'
        cls.sdk.mkdir()
        cls.src = cls.root/'src'
        cls.src.mkdir()
        cls.refs = cls.root/'trusted'
        cls.refs.mkdir()
        cls.classes = cls.root/'original'
        cls.classes.mkdir()
        # A tiny SDK suffices to compile the real GeneratedVisualEntry wrapper.
        for name,body in (
                ('ClientModuleScope','public class ClientModuleScope {}'),
                ('DynamicClientMechanic','public interface DynamicClientMechanic { void onLoad(ClientModuleScope s) throws Exception; }')):
            (cls.root/(name+'.java')).write_text('package com.watermelon0117.aicraft.dynamic.client;\n'+body)
        subprocess.run([JAVAC,'--release','21','-proc:none','-d',str(cls.sdk),
                        *map(str,cls.root.glob('*.java'))],check=True,cwd=cls.root,timeout=45)
        cp = cls.root/'aicraft-functional/build/dynamic-module-classpath.txt'
        cp.parent.mkdir(parents=True)
        cp.write_text(str(cls.sdk)+'\n',encoding='utf-8')
        cls.config = {'workspace':str(cls.root),'java_home':str(Path(JAVAC).resolve().parents[1])}
        (cls.src/'Main.java').write_text(MAIN)
        (cls.src/'Scene.java').write_text(SCENE)
        (cls.refs/'ReportBuilder.java').write_text(REVIEW)
        (cls.refs/'TimelinePreview.java').write_text(PREVIEW)
        # Build the expected artifact separately, without the recompiler.
        inputs = sorted(cls.src.glob('*.java')) + sorted(cls.refs.glob('*.java'))
        inputs = wiring.prepare(inputs,cls.root)
        subprocess.run([JAVAC,'--release','21','-encoding','UTF-8','-proc:none',
                        '-classpath',str(cls.sdk),'-d',str(cls.classes),*map(str,inputs)],
                       check=True,cwd=cls.root,timeout=45)
        cls.files = {p.relative_to(cls.classes).as_posix():p for p in cls.classes.rglob('*.class')}
        cls.files[wiring.META] = inputs[-1].with_name('metadata.json')
        cls.entries = {key:path.read_bytes() for key,path in cls.files.items()}
        cls.artifact = pack(cls.entries)

    def test_real_compiler_uses_same_helpers_and_generated_entry(self):
        original = subprocess.run
        location = report_preflight.__file__
        def watch(cmd, **opts):
            self.assertEqual(opts['shell'],False)
            self.assertNotEqual(opts['cwd'],self.src)
            self.assertNotIn('JAVA_TOOL_OPTIONS',opts['env'])
            self.assertNotIn('JDK_JAVAC_OPTIONS',opts['env'])
            self.assertNotIn('CODEX_HOME',opts['env'])
            arguments = Path(cmd[-1][1:]).read_text(encoding='utf-8')
            self.assertIn('"-proc:none"',arguments)
            self.assertIn('"-implicit:none"',arguments)
            self.assertIn('GeneratedVisualEntry.java',arguments)
            self.assertIn('ReportBuilder.java',arguments)
            self.assertIn('TimelinePreview.java',arguments)
            return original(cmd,**opts)
        with patch.dict(os.environ, {'JAVA_TOOL_OPTIONS':'bad','JDK_JAVAC_OPTIONS':'bad','CODEX_HOME':'private'}), \
             patch.object(verifier.subprocess,'run',side_effect=watch) as spy:
            self.assertIs(verifier.verify_compilation(self.config,self.artifact,self.src,self.refs),True)
            spy.assert_called_once()
            self.assertFalse(spy.call_args.kwargs['cwd'].exists())
        self.assertEqual(location,report_preflight.__file__)
        self.assertEqual(sorted(p.name for p in self.src.iterdir()),['Main.java','Scene.java'])

    def test_changed_source_fails_even_with_a_valid_previously_compiled_jar(self):
        with tempfile.TemporaryDirectory(dir=self.root) as tmp:
            alternate = Path(tmp)
            (alternate/'Main.java').write_text(MAIN.replace('+radius','-radius'))
            (alternate/'Scene.java').write_text(SCENE)
            with self.assertRaisesRegex(ValueError,'differs'):
                verifier.verify_compilation(self.config,self.artifact,alternate,self.refs)

    def test_changed_trusted_helper_cannot_be_substituted(self):
        with tempfile.TemporaryDirectory(dir=self.root) as tmp:
            alternate = Path(tmp)
            (alternate/'ReportBuilder.java').write_text(REVIEW.replace('return 7','return 8'))
            (alternate/'TimelinePreview.java').write_text(PREVIEW)
            with self.assertRaisesRegex(ValueError,'differs'):
                verifier.verify_compilation(self.config,self.artifact,self.src,alternate)

    def test_exact_membership_including_nested_classes_and_generated_metadata(self):
        for name in ('aicraft/dynamic/Main$Paint.class','aicraft/dynamic/GeneratedVisualEntry.class',
                     'aicraft/dynamic/ReportBuilder.class',wiring.META):
            self.assertIn(name,self.entries)
            with self.subTest(missing=name),self.assertRaises(ValueError):
                verifier._compare(pack({k:v for k,v in self.entries.items() if k != name}),self.files)
            with self.subTest(replaced=name),self.assertRaises(ValueError):
                verifier._compare(pack({**self.entries,name:b'changed'}),self.files)
        for name in ('aicraft/dynamic/Other.class','aicraft/dynamic/main.class',
                     'META-INF/versions/21/aicraft/dynamic/Main.class','assets/other.jar','../icon.png'):
            with self.subTest(extra=name),self.assertRaises(ValueError):
                verifier._compare(pack({**self.entries,name:b'extra'}),self.files)

    def test_invalid_archive_or_untrusted_sdk_stops_before_javac(self):
        with patch.object(verifier.subprocess,'run') as spy:
            with self.assertRaises(ValueError):
                verifier.verify_compilation(self.config,b'not a JAR',self.src,self.refs)
            unsafe = self.root/'unsafe-classpath'
            unsafe.write_text(str(self.src),encoding='utf-8')
            with self.assertRaises(ValueError):
                verifier.verify_compilation(dict(self.config,safety_classpath_file=str(unsafe)),
                                            self.artifact,self.src,self.refs)
            spy.assert_not_called()

    def test_compiler_failure_or_timeout_always_blocks(self):
        for result in (subprocess.CompletedProcess([],1),subprocess.TimeoutExpired('javac',60)):
            with patch.object(verifier.subprocess,'run',side_effect=[result]),self.assertRaises(ValueError):
                verifier.verify_compilation(self.config,self.artifact,self.src,self.refs)


if __name__ == '__main__':
    unittest.main()
