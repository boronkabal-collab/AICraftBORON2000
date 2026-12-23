package aicraft.dynamic;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/** Data types for the dynamic box renderer. Angles are in degrees and time is in seconds. */
public final class SharedModelData {
    private SharedModelData() {}

    private static <T> List<T> freeze(List<T> src) {
        return src == null ? List.of() : List.copyOf(src);
    }

    private static List<Double> vec(List<Double> src) {
        if (src == null) return null;
        for (double d : src) if (!Double.isFinite(d)) throw new IllegalArgumentException("Invalid coordinate");
        return List.copyOf(src);
    }

    public static final class Maps {
        private Maps() {}
        public static <T> Map<String,T> immutable(Map<String,? extends T> src) {
            var out = new LinkedHashMap<String,T>();
            if (src != null) src.forEach((name, value) -> {
                if (name != null && value != null) out.put(name, value);
            });
            return Collections.unmodifiableMap(out);
        }
    }

    public static final class AssetLimits {
        private AssetLimits() {}
        public static final int MAX_TEXTURES=16, TEXTURE_SIZE_MIN=8, TEXTURE_SIZE_MAX=64, PIXEL_BUDGET=262144;
        public static final int MAX_BONES=64, MAX_CUBES=2048, MAX_ANIMATIONS=16, MAX_KEYFRAMES=64, NAME_MAX=32;
        public static final int FRAME_TIME_MIN=1, FRAME_TIME_MAX=100, TEXTURE_SIZE_UNITS_MIN=1, TEXTURE_SIZE_UNITS_MAX=4096;
        public static final double COORD_MIN=-512, COORD_MAX=512, SIZE_MIN=0, SIZE_MAX=256;
        public static final double ROTATION_MIN=-7200, ROTATION_MAX=7200, SCALE_MIN=0, SCALE_MAX=16;
        public static final double UV_MIN=0, UV_MAX=4096, INFLATE_MIN=-16, INFLATE_MAX=16;
        public static final double LENGTH_MIN=.05, LENGTH_MAX=600, TIME_MIN=0, TIME_MAX=600;
        public static final Pattern NAME = Pattern.compile("[a-zA-Z_][a-zA-Z_0-9]{0,31}");
        public static boolean validName(String s) { return s != null && NAME.matcher(s).matches(); }
    }

    public record Geometry(String texture, List<Integer> textureSize, List<Bone> bones) {
        public Geometry {
            textureSize = freeze(textureSize);
            bones = freeze(bones);
        }
        public int cubeCount() { return bones.stream().mapToInt(b -> b.cubes.size()).sum(); }
        public boolean hasShapes() { return bones.stream().anyMatch(b -> !b.shapes.isEmpty() || !b.modifiers.isEmpty()); }
        public Geometry withBones(List<Bone> values) { return new Geometry(texture,textureSize,values); }

        public record Bone(String name, String parent, List<Double> pivot, List<Double> rotation, List<Cube> cubes,
                           List<ShapeSpec> shapes, List<ShapeSpec.Modifier> modifiers, Boolean visible) {
            public Bone {
                cubes = freeze(cubes);
                shapes = freeze(shapes);
                modifiers = freeze(modifiers);
                pivot = vec(pivot);
                rotation = vec(rotation);
            }
            public Bone(String n, String p, List<Double> pivot, List<Double> rotation, List<Cube> boxes) {
                this(n,p,pivot,rotation,boxes,List.of(),List.of(),true);
            }
            public Bone withCubes(List<Cube> boxes) { return new Bone(name,parent,pivot,rotation,boxes,shapes,modifiers,visible); }
            public Bone withParent(String p) { return new Bone(name,p,pivot,rotation,cubes,shapes,modifiers,visible); }
            public Bone withTransform(List<Double> pos, List<Double> rot) {
                return new Bone(name,parent,pos,rot,cubes,shapes,modifiers,visible);
            }
            public Bone withShapes(List<ShapeSpec> specs, List<ShapeSpec.Modifier> mods) {
                return new Bone(name,parent,pivot,rotation,cubes,specs,mods,visible);
            }
            public boolean hasContent() { return !cubes.isEmpty() || !shapes.isEmpty(); }
        }

        public record Cube(List<Double> origin, List<Double> size, List<Double> uv, Double inflate,
                           Boolean mirror, List<Double> pivot, List<Double> rotation, String material) {
            public Cube {
                origin = vec(origin);
                size = vec(size);
                uv = vec(uv);
                rotation = vec(rotation);
                pivot = vec(pivot);
            }
            public Cube(List<Double> pos, List<Double> span, List<Double> tex, Double inflate, Boolean mirror) {
                this(pos,span,tex,inflate,mirror,null,null,null);
            }
            public Cube withBox(List<Double> pos,List<Double> span,List<Double> tex,Double d) {
                return new Cube(pos,span,tex,d,mirror,pivot,rotation,material);
            }
            public boolean rotated() { return rotation != null && rotation.stream().anyMatch(d -> d != 0); }
        }
    }

    public record ShapeSpec(String type, String bone, List<Double> origin, List<Double> size, List<Double> center,
                            String axis, Double radius, Double height, Integer segments, Integer rings, Double thickness,
                            Integer sides, String material, List<Double> rotation, Double inflate, List<Modifier> modifiers) {
        public ShapeSpec {
            origin = vec(origin);
            size = vec(size);
            center = vec(center);
            rotation = vec(rotation);
            modifiers = freeze(modifiers);
        }
        public record Modifier(String type, Integer count, List<Double> offset, Double angle, String axis, List<Double> center) {
            public Modifier { offset = vec(offset); center = vec(center); }
        }
    }

    public static final class Shapes {
        private Shapes() {}
        public static final int CUBE_LIMIT=1024, SEGMENTS_MIN=4, SEGMENTS_MAX=12, RINGS_MIN=2, RINGS_MAX=6;
        public static final int SIDES_MIN=3, SIDES_MAX=8, CONE_STEPS_MAX=6, ARRAY_MAX=32;
        public static final double RADIUS_MIN=.25, RADIUS_MAX=128, THICKNESS_MIN=.1;
        public static final String DEFAULT_BONE = "shapes";
        public static final List<String> TYPES = List.of("box","cylinder","cone","sphere","ring","disc","prism");
        public record Result(Geometry geometry, int cubes, boolean simplified, int dropped, List<String> warnings) {
            public Result { warnings = freeze(warnings); }
        }

        private static int axis(String name) {
            return switch (Objects.toString(name,"y").toLowerCase(Locale.ROOT)) {
                case "x" -> 0;
                case "y" -> 1;
                case "z" -> 2;
                default -> throw new IllegalArgumentException("Invalid shape axis");
            };
        }
        private static double[] triple(List<Double> v, double fallback) {
            if (v == null) return new double[]{fallback,fallback,fallback};
            if (v.size() != 3) throw new IllegalArgumentException("Expected 3 coordinates");
            return new double[]{v.get(0),v.get(1),v.get(2)};
        }
        private static List<Double> xyz(double[] v) { return List.of(v[0],v[1],v[2]); }
        private static int limit(Integer v,int min,int max) { return Math.clamp(v == null ? max : v,min,max); }
        private static double amount(Double value, double fallback, double min, double max) {
            if (value == null) return fallback;
            if (!Double.isFinite(value)) throw new IllegalArgumentException("Nonfinite shape parameter");
            return Math.clamp(value,min,max);
        }
        public static double[][] matrix(double rx,double ry,double rz) {
            double x=Math.toRadians(rx), y=Math.toRadians(ry), z=Math.toRadians(rz);
            double a=Math.cos(x), b=Math.sin(x), c=Math.cos(y), d=Math.sin(y), e=Math.cos(z), f=Math.sin(z);
            return new double[][]{{c*e,b*d*e-a*f,a*d*e+b*f},{c*f,b*d*f+a*e,a*d*f-b*e},{-d,b*c,a*c}};
        }
        public static double[] mul(double[][] m,double[] v) {
            double[] w = new double[3];
            for (int i=0;i<3;i++) for (int j=0;j<3;j++) w[i] += m[i][j]*v[j];
            return w;
        }

        // Axial primitives use thin stacked slices. Split a hollow slice at its inner radius.
        private static List<Geometry.Cube> boxes(ShapeSpec s) {
            String type = Objects.toString(s.type,"box").toLowerCase(Locale.ROOT);
            if (!TYPES.contains(type)) throw new IllegalArgumentException("Unsupported shape " + type);
            double[] pos=triple(s.origin,0), size=triple(s.size,1), center=triple(s.center,0);
            if (type.equals("box")) {
                if (s.origin == null && s.center != null)
                    for (int j=0;j<3;j++) pos[j] = center[j] - size[j]/2;
                return List.of(new Geometry.Cube(xyz(pos),xyz(size),null,s.inflate,false,s.center,s.rotation,s.material));
            }
            if (s.center == null && s.origin != null) center=pos;
            int up=axis(s.axis), width=(up+1)%3, depth=(up+2)%3;
            double radius=amount(s.radius,1,RADIUS_MIN,RADIUS_MAX);
            double thickness=amount(s.thickness,.5,THICKNESS_MIN,radius);
            double height=amount(s.height,switch(type) {
                case "sphere" -> 2*radius;
                case "disc","ring" -> thickness;
                default -> 1;
            },THICKNESS_MIN,AssetLimits.SIZE_MAX);
            int layers = switch(type) {
                case "sphere","cone" -> limit(s.rings,RINGS_MIN,RINGS_MAX);
                default -> 1;
            };
            int slices=limit(s.segments,SEGMENTS_MIN,SEGMENTS_MAX);
            int sides=limit(s.sides,SIDES_MIN,SIDES_MAX);
            List<Geometry.Cube> out=new ArrayList<>();
            for (int i=0;i<layers;i++) {
                double h=(i+.5)/layers;
                double r=radius*switch(type) {
                    case "cone" -> 1-h;
                    case "sphere" -> 2*Math.sqrt(h*(1-h));
                    default -> 1;
                };
                double step=2*r/slices;
                for (int j=0;j<slices;j++) {
                    double z=(j+.5)*step-r;
                    double edge=Math.sqrt(Math.max(0,r*r-z*z)), gap=0;
                    if (type.equals("ring")) gap=Math.sqrt(Math.max(0,(r-thickness)*(r-thickness)-z*z));
                    double left=-edge,right=edge;
                    if (type.equals("prism")) {
                        // Clip the horizontal scanline against each side of a regular polygon.
                        for (int k=0;k<sides;k++) {
                            double angle=2*Math.PI*k/sides;
                            double nx=Math.cos(angle), d=r*Math.cos(Math.PI/sides)-z*Math.sin(angle);
                            if (nx > 1e-8) right=Math.min(right,d/nx);
                            else if (nx < -1e-8) left=Math.max(left,d/nx);
                            else if (d < 0) right=left;
                        }
                    }
                    if (right <= left) continue;
                    size[up]=height/layers;
                    size[depth]=step;
                    pos[up]=center[up]+(h-.5)*height-size[up]/2;
                    pos[depth]=center[depth]+z-step/2;
                    for (int part=0;part<(gap > 0 ? 2 : 1);part++) {
                        double lo=part==0 ? left : gap;
                        double hi=gap>0 && part==0 ? -gap : right;
                        pos[width]=center[width]+lo;
                        size[width]=hi-lo;
                        out.add(new Geometry.Cube(xyz(pos),xyz(size),null,s.inflate,false,xyz(center),s.rotation,s.material));
                    }
                }
            }
            return out;
        }

        private static Geometry.Cube transform(Geometry.Cube cube, ShapeSpec.Modifier mod, int i, int count) {
            String type = Objects.toString(mod.type,"array").toLowerCase(Locale.ROOT);
            int axis = axis(mod.axis);
            double[] p=triple(cube.origin,0), size=triple(cube.size,0), pivot=triple(cube.pivot,0);
            double[] center=triple(mod.center,0), rot=triple(cube.rotation,0), delta=triple(mod.offset,0);
            for (int j=0;j<3;j++) {
                p[j]+=size[j]/2;
                if (cube.pivot==null) pivot[j]=p[j];
            }
            boolean mirror=Boolean.TRUE.equals(cube.mirror);
            switch (type) {
                case "array", "linear", "repeat" -> {
                    for (int j=0;j<3;j++) {
                        p[j]+=i*delta[j];
                        pivot[j]+=i*delta[j];
                    }
                }
                case "mirror" -> {
                    p[axis]=2*center[axis]-p[axis];
                    pivot[axis]=2*center[axis]-pivot[axis];
                    for (int j=0;j<3;j++) if (j!=axis) rot[j]*=-1;
                    mirror=!mirror;
                }
                case "radial", "radial_array", "rotate" -> {
                    double[] angles=new double[3];
                    angles[axis]=amount(mod.angle,360.0/count,-7200,7200)*i;
                    double[][] m=matrix(angles[0],angles[1],angles[2]);
                    for (int j=0;j<3;j++) {
                        p[j]-=center[j];
                        pivot[j]-=center[j];
                    }
                    p=mul(m,p);
                    pivot=mul(m,pivot);
                    for (int j=0;j<3;j++) {
                        p[j]+=center[j];
                        pivot[j]+=center[j];
                        rot[j]+=angles[j];
                    }
                }
                default -> throw new IllegalArgumentException("Invalid modifier " + type);
            }
            for (int j=0;j<3;j++) p[j]-=size[j]/2;
            return new Geometry.Cube(xyz(p),cube.size,cube.uv,cube.inflate,mirror,xyz(pivot),xyz(rot),cube.material);
        }

        private static int repeat(List<Geometry.Cube> boxes, List<ShapeSpec.Modifier> mods, int start, int max) {
            int dropped=0;
            if (mods.size() > 16) throw new IllegalArgumentException("Too many shape modifiers");
            for (var mod : mods) {
                int count="mirror".equalsIgnoreCase(mod.type) ? 2 : limit(mod.count==null ? 2 : mod.count,1,ARRAY_MAX);
                int initial=boxes.size();
                for (int n=1;n<count;n++) for (int j=start;j<initial;j++) {
                    if (boxes.size() >= max) dropped++;
                    else boxes.add(transform(boxes.get(j),mod,n,count));
                }
            }
            return dropped;
        }
        public static Result expand(Geometry g,List<ShapeSpec> extra) { return expand(g,extra,CUBE_LIMIT); }
        public static Result expand(Geometry g,List<ShapeSpec> extra,int limit) {
            int budget=Math.clamp(limit,0,AssetLimits.MAX_CUBES);
            Map<String,Geometry.Bone> parts=new LinkedHashMap<>();
            Map<String,List<ShapeSpec>> specs=new LinkedHashMap<>();
            for (var bone:g.bones) {
                if (parts.put(bone.name,bone)!=null) throw new IllegalArgumentException("Duplicate bone");
                specs.put(bone.name,new ArrayList<>(bone.shapes));
            }
            for (var s:freeze(extra)) {
                String name=s.bone==null || s.bone.isBlank() ? DEFAULT_BONE : s.bone;
                parts.computeIfAbsent(name,k->new Geometry.Bone(k,null,null,null,List.of()));
                specs.computeIfAbsent(name,k->new ArrayList<>()).add(s);
            }
            if (parts.size() > AssetLimits.MAX_BONES) throw new IllegalArgumentException("Too many bones");
            List<Geometry.Bone> bones=new ArrayList<>();
            int dropped=0;
            for (var bone:parts.values()) {
                List<Geometry.Cube> out=new ArrayList<>();
                for (var c:bone.cubes) {
                    if (out.size()<budget) out.add(c);
                    else dropped++;
                }
                for (var s:specs.get(bone.name)) {
                    if (out.size()>=budget) { dropped++; continue; }
                    int start=out.size();
                    for (var c:boxes(s)) {
                        if (out.size()<budget) out.add(c);
                        else dropped++;
                    }
                    dropped+=repeat(out,s.modifiers,start,budget);
                }
                dropped+=repeat(out,bone.modifiers,0,budget);
                budget-=out.size();
                bones.add(bone.withCubes(out).withShapes(List.of(),List.of()));
            }
            Geometry result=g.withBones(bones);
            return new Result(result,result.cubeCount(),dropped>0,dropped,
                    dropped>0 ? List.of("Geometry truncated to the cube budget") : List.of());
        }
    }

    public record Keyframe(double time,double x,double y,double z) {
        public Keyframe {
            if (!(Double.isFinite(time) && Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)))
                throw new IllegalArgumentException("Nonfinite keyframe");
        }
        public double get(int axis) {
            return switch (axis) {
                case 0 -> x;
                case 1 -> y;
                case 2 -> z;
                default -> throw new IllegalArgumentException("Expected axis 0 to 2");
            };
        }
    }

    public record Channel(List<Keyframe> keyframes) {
        public Channel {
            keyframes=freeze(keyframes).stream().sorted(Comparator.comparingDouble(Keyframe::time)).toList();
        }
        public static Channel of(Keyframe... values) { return new Channel(List.of(values)); }
        public boolean isEmpty() { return keyframes.isEmpty(); }
        public double lastTime() { return isEmpty() ? 0 : keyframes.getLast().time; }
        public Channel withKeyframes(List<Keyframe> list) { return new Channel(list); }
        public double[] sample(double time, double[] defaults) {
            if (isEmpty()) return defaults.clone();
            Keyframe low=keyframes.getFirst();
            for (var high:keyframes) {
                if (time<high.time && high.time>low.time) {
                    double fraction=Math.clamp((time-low.time)/(high.time-low.time),0,1);
                    double[] result=new double[3];
                    for (int j=0;j<3;j++) result[j]=low.get(j)+(high.get(j)-low.get(j))*fraction;
                    return result;
                }
                low=high;
            }
            return new double[]{low.x,low.y,low.z};
        }
    }

    public record Animation(Boolean loop,Double length,Map<String,BoneAnimation> bones) {
        public Animation { bones=Maps.immutable(bones); }
        public boolean loops() { return Boolean.TRUE.equals(loop); }
        public double effectiveLength() {
            if (length!=null && Double.isFinite(length) && length>0) return length;
            return bones.values().stream().mapToDouble(BoneAnimation::lastTime).max().orElse(0);
        }
        public boolean hasKeyframes() { return bones.values().stream().anyMatch(a->!a.isEmpty()); }
        public Animation withBones(Map<String,BoneAnimation> values) { return new Animation(loop,length,values); }
        public record BoneAnimation(Channel rotation,Channel position,Channel scale) {
            public BoneAnimation {
                if (rotation==null) rotation=Channel.of();
                if (position==null) position=Channel.of();
                if (scale==null) scale=Channel.of();
            }
            public boolean isEmpty() { return rotation.isEmpty() && position.isEmpty() && scale.isEmpty(); }
            public double lastTime() { return Math.max(scale.lastTime(),Math.max(position.lastTime(),rotation.lastTime())); }
        }
    }

    public static final class AnimationSampler {
        private AnimationSampler() {}
        public static double localTime(Animation a,double seconds) {
            if (a==null || !Double.isFinite(seconds)) return 0;
            double end=a.effectiveLength();
            if (end<=0) return 0;
            return a.loops() ? ((seconds%end)+end)%end : Math.clamp(seconds,0,end);
        }
        public static boolean finished(Animation a,double seconds) {
            return a==null || (!a.loops() && seconds>=a.effectiveLength());
        }
        public static Pose sample(Animation a,double seconds) {
            if (a==null || !a.hasKeyframes()) return Pose.EMPTY;
            double t=localTime(a,seconds);
            var result=new LinkedHashMap<String,double[]>();
            a.bones.forEach((name,b)->{
                double[] pose=new double[9];
                System.arraycopy(b.position.sample(t,new double[3]),0,pose,0,3);
                System.arraycopy(b.rotation.sample(t,new double[3]),0,pose,3,3);
                System.arraycopy(b.scale.sample(t,new double[]{1,1,1}),0,pose,6,3);
                result.put(name,pose);
            });
            return new Pose(result);
        }
    }

    public record Pose(Map<String,double[]> bones) {
        public static final double[] IDENTITY={0,0,0,0,0,0,1,1,1};
        public static final Pose EMPTY=new Pose(Map.of());
        public Pose { bones=Maps.immutable(bones); }
        public boolean isEmpty() { return bones.isEmpty(); }
        public double[] of(String name) { return bones.getOrDefault(name,IDENTITY).clone(); }
        public static Pose lerp(Pose a,Pose b,double alpha) {
            var names=new java.util.LinkedHashSet<>(a.bones.keySet());
            names.addAll(b.bones.keySet());
            var result=new LinkedHashMap<String,double[]>();
            for (String name:names) {
                double[] v=a.of(name), w=b.of(name);
                for (int j=0;j<9;j++) v[j]+=(w[j]-v[j])*Math.clamp(alpha,0,1);
                result.put(name,v);
            }
            return new Pose(result);
        }
    }
}
