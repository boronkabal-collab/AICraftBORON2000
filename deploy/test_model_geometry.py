"""Check the self-contained geometry library without loading Minecraft or any generated module."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


HELPER = Path(__file__).parent / 'dynamic/preview-reference/SharedModelData.java'
CHECK = """
import aicraft.dynamic.SharedModelData.*;
import java.util.*;

class GeometryCheck {
    static ShapeSpec shape(String kind, List<ShapeSpec.Modifier> modifiers) {
        return new ShapeSpec(kind, null, null, null, null, "y", 2., 3., 8, 4, .5, 6,
                             null, null, null, modifiers);
    }
    public static void main(String[] args) {
        Geometry g = new Geometry("sample", List.of(16, 16), List.of());
        for (String kind : Shapes.TYPES) {
            var result = Shapes.expand(g, List.of(shape(kind, List.of())), 8);
            assert result.cubes() > 0 && result.cubes() <= 8 : kind;
            assert result.geometry().cubeCount() == result.cubes();
            for (var c : result.geometry().bones().getFirst().cubes()) {
                for (double size : c.size()) assert size > 0 && Double.isFinite(size) : kind;
            }
        }
        var sphere = Shapes.expand(g, List.of(shape("sphere", List.of())), 2);
        assert sphere.simplified() && sphere.cubes() == 2 && sphere.dropped() > 0;
        var array = new ShapeSpec.Modifier("array", 3, List.of(2.,0.,0.), null, "x", null);
        var mirror = new ShapeSpec.Modifier("mirror", null, null, null, "x", null);
        var boxes = Shapes.expand(g, List.of(shape("box", List.of(array,mirror))))
                          .geometry().bones().getFirst().cubes();
        assert boxes.size() == 6;
        assert boxes.get(2).origin().getFirst() == 4;
        assert boxes.getLast().origin().getFirst() == -5 && boxes.getLast().mirror();
        var rotated = Shapes.mul(Shapes.matrix(0,0,90), new double[]{1,0,0});
        assert Math.abs(rotated[0]) < 1e-8 && Math.abs(rotated[1]-1) < 1e-8;
        var channel = Channel.of(new Keyframe(2, 4, 8, 12), new Keyframe(0, 0, 0, 0));
        var track = new Animation.BoneAnimation(null,channel,null);
        var loop = new Animation(true,null,Map.of("left",track));
        var pose = AnimationSampler.sample(loop,3.);
        assert Arrays.equals(pose.of("left"),new double[]{2,4,6,0,0,0,1,1,1});
        assert Pose.lerp(Pose.EMPTY,pose,.5).of("left")[1] == 2;
        assert !AnimationSampler.finished(loop,3.);
        assert AnimationSampler.finished(new Animation(false,null,loop.bones()),3.);
    }
}
"""


@unittest.skipUnless(shutil.which('javac') and shutil.which('java'), 'Requires JDK 21')
class GeometryTests(unittest.TestCase):
    def test_expansion_and_animation(self):
        with tempfile.TemporaryDirectory() as tmp:
            check = Path(tmp) / 'GeometryCheck.java'
            check.write_text(CHECK, encoding='utf-8')
            subprocess.run(['javac', '--release', '21', '-encoding', 'UTF-8', '-proc:none', '-d', tmp,
                            str(HELPER.resolve()), str(check)], check=True, timeout=60, cwd=tmp)
            subprocess.run(['java', '-ea', '-cp', tmp, 'GeometryCheck'], check=True, timeout=30, cwd=tmp)
