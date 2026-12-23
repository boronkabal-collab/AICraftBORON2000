"""Compile tiny API stand-ins, then inspect their bytes. No JVM loads a candidate."""
import io
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
import zipfile

from lighting_bytecode import inspect_lights


SOURCE = """package aicraft.dynamic;
interface VertexConsumer {
    void setLight(int light);
    void setUv2(int block, int sky);
}
class LightTexture {
    static final int FULL_BRIGHT = (15 << 20) | (15 << 4);
    static int pack(int a, int b) { return a << 4 | b << 20; }
}
class Dispatcher {
    void renderSingleBlock(Object state, int light, int overlay) {}
    void setLight(long unrelated) {}
}
class RenderType {
    static Object debugQuads() { return null; }
}
public class Client {
    static int overlay;
    void direct(VertexConsumer v, Dispatcher d) {
        v.setLight(LightTexture.FULL_BRIGHT);
        d.renderSingleBlock(null, 0x00F0_00F0, overlay);
        v.setUv2(240, 240);
        v.setLight(LightTexture.pack(15, 15));
        RenderType.debugQuads();
    }
    void lit(VertexConsumer v, Dispatcher d, boolean glow, int light) {
        v.setLight(light);
        v.setLight(glow ? 15728880 : light);
        v.setLight(glow ? light : 15728880);
        d.renderSingleBlock(null, glow ? light : 15728880, overlay);
        d.renderSingleBlock(null, light, 15728880);
        d.setLight(15728880L);
        v.setUv2(240, 48);
        v.setLight(LightTexture.pack(15, 0));
    }
    static class Part {
        static String[] padding() { return new String[] {PADDING}; }
        void draw(int i, VertexConsumer v, Dispatcher d, int overlay) {
            switch (i) {
                case -5: i++; break; case 4096: i--; break;
            }
            switch (i) {
                case 1: i++; break; case 2: i--; break; case 3: i+=4; break;
            }
            v.setLight(15_728_880);
            d.renderSingleBlock(null, (240 << 16) + 240, overlay);
        }
    }
}
""".replace('PADDING', ','.join('"value%d"' % i for i in range(270)))


def compile_fixture(debug, source=SOURCE):
    with tempfile.TemporaryDirectory() as tmp:
        folder = Path(tmp)
        (folder/'Client.java').write_text(source, encoding='utf-8')
        subprocess.run(['javac', '--release', '21', '-proc:none', debug, '-d', tmp, 'Client.java'],
                       cwd=tmp, check=True, timeout=30, stdin=subprocess.DEVNULL)
        data = io.BytesIO()
        with zipfile.ZipFile(data, 'w', compression=zipfile.ZIP_DEFLATED) as out:
            for path in folder.rglob('*.class'):
                out.write(path, path.relative_to(folder).as_posix())
            out.writestr('metadata.txt', 'v.setLight(15728880)')
        return data.getvalue()


@unittest.skipUnless(shutil.which('javac'), 'A local JDK 21 compiler is required')
class LightingBytecodeTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.hits = list(inspect_lights(compile_fixture('-g')))

    def test_folded_constant_rejected_only_on_live_path(self):
        from engineering_lighting import check_lighting, LightingError
        source = """package aicraft.dynamic;
        public class Client {
            interface VertexConsumer { void setLight(int light); }
            void renderBody(VertexConsumer v) { v.setLight((240 << 16) + 240); }
        }"""
        check_lighting({'Client.java':source})
        with self.assertRaisesRegex(LightingError, r'\[lighting\] Client.java:4'):
            check_lighting({'Client.java':source}, compile_fixture('-g', source))
        preview = source.replace('renderBody', 'renderPreview')
        check_lighting({'Client.java':preview}, compile_fixture('-g', preview))

    def test_exact_calls_and_javac_source_lines(self):
        def line(text):
            return next(i for i, row in enumerate(SOURCE.splitlines(), 1) if text in row)

        self.assertCountEqual(self.hits, [
            ('Client.java', 'direct', line('v.setLight(LightTexture.FULL_BRIGHT)'), 'full'),
            ('Client.java', 'direct', line('0x00F0_00F0'), 'full'),
            ('Client.java', 'direct', line('v.setUv2(240, 240)'), 'full'),
            ('Client.java', 'direct', line('LightTexture.pack(15, 15)'), 'full'),
            ('Client.java', 'direct', line('RenderType.debugQuads()'), 'unlit'),
            ('Client.java', 'draw', line('15_728_880'), 'full'),
            ('Client.java', 'draw', line('(240 << 16)'), 'full'),
        ])

    def test_conditional_glow_and_unrelated_constants_are_not_findings(self):
        self.assertFalse(any(method == 'lit' for _, method, _, _ in self.hits))

    def test_missing_debug_info_uses_outer_source_name_and_zero_line(self):
        self.assertCountEqual(inspect_lights(compile_fixture('-g:none')),
                              [(source, method, 0, issue) for source, method, _, issue in self.hits])


if __name__ == '__main__':
    unittest.main()
