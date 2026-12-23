"""Source-only checks for generated renderers. No game, compiler or model needed."""
import unittest

from engineering_lighting import LightingError, check_lighting


def sources(**classes):
    return {name + '.java': ('package aicraft.dynamic;\n' + body).encode('utf-8')
            for name, body in classes.items()}


# Small excerpts of the relevant callbacks. Imports and unrelated geometry are omitted.
HAND = """
class Client implements DynamicClientMechanic {
    public void onLoad(ClientModuleScope scope) {
        scope.listen(RenderHandEvent.class, e -> {
            e.setCanceled(true);
            ForgeArt.draw(e.getPoseStack(), e.getMultiBufferSource(), e.getPackedLight());
        });
    }
}
"""

BODY = """
class ForgeArt {
    static void draw(PoseStack pose, MultiBufferSource buffers, int light) {
        var v = buffers.getBuffer(RenderType.entityCutoutNoCull(texture));
        v.addVertex(pose.last(), 0, 0, 0).setColor(0xffd49a32).setUv(0, 0)
         .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose.last(), 0, 1, 0);
    }
}
"""

DRONE = """
class DroneVisual {
    static void install(ClientModuleScope scope) {
        scope.listen(RenderLivingEvent.Post.class, e -> {
            box(e.getPoseStack(), e.getMultiBufferSource(), e.getPackedLight());
        });
    }
    static void box(PoseStack p, MultiBufferSource b, int light) {
        Minecraft.getInstance().getBlockRenderer().renderSingleBlock(
            Blocks.DARK_OAK_PLANKS.defaultBlockState(), p, b, light, OverlayTexture.NO_OVERLAY);
    }
}
"""


class LightingRegressionTests(unittest.TestCase):
    def test_gauntlet_helper_must_not_discard_light_from_hand(self):
        for value in ('15728880', '0xF000F0', 'LightTexture.FULL_BRIGHT'):
            with self.subTest(value=value), self.assertRaises(LightingError):
                bad = BODY.replace('setLight(light)', f'setLight({value})')
                check_lighting(sources(Client=HAND, ForgeArt=bad))

    def test_drone_body_follows_living_entity_light(self):
        check_lighting(sources(DroneVisual=DRONE))
        bad = DRONE.replace('p, b, light,', 'p, b, 15728880,')
        with self.assertRaises(LightingError):
            check_lighting(sources(DroneVisual=bad))

    def test_debug_quads_are_unlit_even_without_a_brightness_constant(self):
        saw = """
        class SawClient {
            void hand(RenderHandEvent e) {
                e.setCanceled(true);
                draw(e.getPoseStack(), e.getMultiBufferSource());
            }
            void draw(PoseStack p, MultiBufferSource b) {
                var v = b.getBuffer(RenderType.debugQuads());
                v.addVertex(p.last(), 0, 0, 0).setColor(0xff51483a);
            }
        }
        """
        with self.assertRaises(LightingError):
            check_lighting(sources(SawClient=saw))

    def test_textured_body_requires_normals_as_well_as_light(self):
        bad = BODY.replace('.setNormal(pose.last(), 0, 1, 0)', '')
        with self.assertRaises(LightingError):
            check_lighting(sources(Client=HAND, ForgeArt=bad))

    def test_hand_and_worn_layer_share_lit_model(self):
        layer = """
        class Worn extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
            public void render(PoseStack p, MultiBufferSource b, int packedLight, AbstractClientPlayer a,
                               float walk, float speed, float partial, float age, float yaw, float pitch) {
                ForgeArt.draw(p, b, packedLight);
            }
        }
        """
        check_lighting(sources(Client=HAND, Worn=layer, ForgeArt=BODY))

    def test_separate_glowing_trim_is_allowed(self):
        art = BODY.replace('var v =', 'renderGlow(pose, buffers);\n        var v =')
        art = art.rstrip()[:-1] + """
            static void renderGlow(PoseStack pose, MultiBufferSource buffers) {
                var v = buffers.getBuffer(RenderType.entityTranslucentEmissive(runes));
                v.addVertex(pose.last(), 0, 0, 0).setColor(0xff33bbff).setUv(0, 0)
                 .setOverlay(OverlayTexture.NO_OVERLAY).setLight(15728880).setNormal(pose.last(), 0, 1, 0);
            }
        }
        """
        check_lighting(sources(Client=HAND, ForgeArt=art))

    def test_only_emissive_parts_use_full_brightness(self):
        art = BODY.replace('var v =', 'boolean glow = part.isEmissive(); var v =')
        art = art.replace('setLight(light)', 'setLight(glow ? LightTexture.FULL_BRIGHT : light)')
        check_lighting(sources(Client=HAND, ForgeArt=art))

    def test_gui_and_preview_can_be_bright_alongside_lit_gameplay(self):
        preview = """
        class Preview {
            void install(ClientModuleScope scope) {
                OwnerVisualCapture.install(scope, id, version, p -> {
                    ForgeArt.draw(p, buffers, 15728880);
                    mc.getItemRenderer().renderStatic(stack, ItemDisplayContext.GUI, LightTexture.FULL_BRIGHT,
                        OverlayTexture.NO_OVERLAY, p, buffers, mc.level, 0);
                });
            }
        }
        """
        check_lighting(sources(Client=HAND, ForgeArt=BODY, Preview=preview))

    def test_pure_glow_effect_without_a_solid_body(self):
        effect = """
        class BeamVisual {
            void renderGlow(RenderLevelStageEvent e) {
                var v = buffers.getBuffer(RenderType.entityTranslucentEmissive(beam));
                v.addVertex(e.getPoseStack().last(), 0, 0, 0).setColor(0x88ffffff).setUv(0, 0)
                 .setOverlay(OverlayTexture.NO_OVERLAY).setLight(15728880).setNormal(0, 1, 0);
            }
        }
        """
        check_lighting(sources(BeamVisual=effect))

    def test_server_logic_does_not_need_a_renderer(self):
        check_lighting(sources(Main='class Main { int cooldown() { return 120; } }'))

    def test_preview_scene_does_not_shadow_real_draw(self):
        extra = """
        class Capture {
            void attach() {
                TimelinePreview.install(scope, id, version, new TimelinePreview.Scene() {
                    public void draw(PoseStack pose) {
                        mc.getBlockRenderer().renderSingleBlock(block, pose, buffers, 15728880, 0);
                    }
                });
            }
        }
        """
        check_lighting(sources(Client=HAND, ForgeArt=BODY, Capture=extra))
        with self.assertRaises(LightingError):
            check_lighting(sources(Client=HAND.replace('e.getPackedLight()', '15728880'),
                                   ForgeArt=BODY, Capture=extra))

    def test_world_trajectory_buffer_is_not_a_held_model(self):
        scene = """class Forecast {
            void render(RenderLevelStageEvent e) {
                var b = buffers.getBuffer(RenderType.debugQuads());
                for (var point : points) glow(b,point);
            }
        }"""
        check_lighting(sources(Forecast=scene))
        with self.assertRaises(LightingError):
            check_lighting(sources(Forecast=scene.replace('RenderLevelStageEvent', 'RenderHandEvent')))

    def test_world_model_sample_and_classic_fullbright_alias(self):
        model = """class Statue {
            void renderWorld(PoseStack p, MultiBufferSource b) {
                int light = LevelRenderer.getLightColor(level, pos);
                renderer.renderSingleBlock(block, p, b, light, 0);
            }
        }"""
        check_lighting(sources(Statue=model))
        for bad in ('LightTexture.pack(15, 15)', '0x00F0_00F0', '15_728_880'):
            with self.assertRaisesRegex(LightingError, r'\[lighting\] Statue.java:5'):
                check_lighting(sources(Statue=model.replace('LevelRenderer.getLightColor(level, pos)', bad)))

    def test_preflight_saves_repair_hint_before_variant_reservation(self):
        import json
        import tempfile
        from pathlib import Path
        from unittest.mock import patch
        import build_dynamic_module as builder
        with tempfile.TemporaryDirectory() as name, patch.object(builder, 'ROOT', Path(name)):
            rid = 'a' * 24
            folder = Path(name)/'deploy/dynamic'/rid
            folder.mkdir(parents=True)
            for f, data in sources(DroneVisual=DRONE.replace('p, b, light,', 'p, b, 15728880,')).items():
                (folder/f).write_bytes(data)
            with self.assertRaises(LightingError):
                builder.check_new_visuals({'state_directory':name},rid,'b'*64,'v1')
            job = Path(name)/'jobs'/rid
            data = json.loads((job/'last-test-diagnostic.json').read_bytes())
            self.assertEqual(data['request_id'], rid)
            self.assertTrue(data['error'].startswith('[lighting] DroneVisual.java:'))
            self.assertEqual(data['jar_sha256'], 'b'*64)


if __name__ == '__main__':
    unittest.main()
