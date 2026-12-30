using System;
using System.Collections.Generic;
using System.Linq;
using System.Text;
using UnityEditor;
using UnityEditor.Animations;
using UnityEngine;
using Object = UnityEngine.Object;

namespace Keshin.Unity
{
    /// <summary>
    /// アバターの記述子から FX レイヤー・表情メニュー・パラメーターを見つけ、FX のクリップの曲線がどの物体を指すかを決める（設計書「ギミックの作り方」）。
    /// メッシュを読む前に、ギミックで出せる物体（<see cref="CanShow"/>・<see cref="CanDraw"/>）を知るために使う。
    /// <list type="bullet">
    /// <item>VRChat SDK の型は参照しない。記述子は型の名前で探し、欄は名前で読む</item>
    /// <item>曲線の道筋はそのまま探し、無ければ <c>path_0x&lt;16 進&gt;_…</c> の形のもの（取り出したアバターで名前が戻らなかったもの）を、今の階層の道筋の CRC32 と照らし合わせて 1 つだけ合えば使う。
    /// シェイプキーの名前（<c>blendShape.path_0x…</c>）も同じ形で、16 進はシェイプキーの名前の CRC32</item>
    /// <item>部品（描画以外）の曲線は、曲線の型が部品の型ならその型の最初の部品を指す。型が MonoBehaviour としか分からない
    /// （取り出したクリップ）ときは、クリップの中の曲線ごと（道筋と欄の名前ごと）のスクリプトの参照の型の名前と同じ型の部品が 1 つだけあればそれを指す</item>
    /// </list>
    /// </summary>
    internal sealed class FxScan
    {
        private const string DescriptorType = "VRC.SDK3.Avatars.Components.VRCAvatarDescriptor";
        private const int FxLayer = 5;

        private readonly Transform root;
        private readonly Dictionary<string, Transform?> byPath = new Dictionary<string, Transform?>();
        private readonly Dictionary<uint, Transform?> byCrc = new Dictionary<uint, Transform?>();
        private readonly HashSet<Transform> turnedOn = new HashSet<Transform>();
        private readonly HashSet<GameObject> rendererOn = new HashSet<GameObject>();
        private readonly HashSet<Behaviour> componentOn = new HashSet<Behaviour>();
        private readonly HashSet<GameObject> emissionOn = new HashSet<GameObject>();
        private readonly Dictionary<AnimationClip, AnimationClip> overrides = new Dictionary<AnimationClip, AnimationClip>();
        private readonly Dictionary<AnimationClip, Dictionary<(string Path, string Attribute), List<MonoScript>>> scripts = new Dictionary<AnimationClip, Dictionary<(string Path, string Attribute), List<MonoScript>>>();

        public FxScan(GameObject avatar)
        {
            root = avatar.transform;
            foreach (var t in avatar.GetComponentsInChildren<Transform>(true))
            {
                if (t == root) continue;
                var path = AnimationUtility.CalculateTransformPath(t, root);
                byPath[path] = byPath.ContainsKey(path) ? null : t;
                var crc = Crc32(path);
                byCrc[crc] = byCrc.ContainsKey(crc) ? null : t;
            }
            ReadDescriptor(avatar);
            if (Fx == null) return;
            foreach (var clip in Fx.animationClips.Distinct()) Scan(Clip(clip));
        }

        /// <summary>FX レイヤーのアニメーター。記述子が無いか FX を差し替えていなければ null</summary>
        public AnimatorController? Fx { get; private set; }

        /// <summary>表情メニュー（VRCExpressionsMenu）。無ければ null</summary>
        public Object? Menu { get; private set; }

        /// <summary>表情のパラメーター（VRCExpressionParameters）。無ければ null</summary>
        public Object? Parameters { get; private set; }

        /// <summary>Base レイヤーのアニメーター（ごろ寝の姿勢を探すのに使う）。無ければ null</summary>
        public AnimatorController? Base { get; private set; }

        /// <summary>Gesture レイヤーのアニメーター（手の形を探すのに使う）。無ければ null</summary>
        public AnimatorController? Gesture { get; private set; }

        /// <summary><c>path_0x…</c> の道筋を CRC32 で戻した数（同じ道筋は 1 回と数える）</summary>
        public int ResolvedByCrc => crcResolved.Count;

        private readonly HashSet<string> crcResolved = new HashSet<string>();

        /// <summary>AnimatorOverrideController で差し替えたクリップがあれば、そちら</summary>
        public AnimationClip Clip(AnimationClip clip) => overrides.TryGetValue(clip, out var o) ? o : clip;

        /// <summary>曲線の道筋が指す物体。根（空の道筋）・見つからないもの・同じ道筋が 2 つあるものは null</summary>
        public Transform? Resolve(string path)
        {
            if (path.Length == 0) return null;
            if (byPath.TryGetValue(path, out var t)) return t;
            var found = root.Find(path);
            if (found != null) return found;
            if (!TryHash(path, out var crc) || !byCrc.TryGetValue(crc, out t) || t == null) return null;
            crcResolved.Add(path);
            return t;
        }

        /// <summary>自分と親のうち非アクティブなものが、どれも FX のクリップでアクティブにできる（根は見ない）</summary>
        public bool CanShow(GameObject go)
        {
            for (var t = go.transform; t != null && t != root; t = t.parent)
            {
                if (!t.gameObject.activeSelf && !turnedOn.Contains(t)) return false;
            }
            return true;
        }

        /// <summary>描画が有効か FX のクリップで有効にでき、物体も <see cref="CanShow"/></summary>
        public bool CanDraw(Renderer r) => (r.enabled || rendererOn.Contains(r.gameObject)) && CanShow(r.gameObject);

        /// <summary>部品（描画以外）が有効か、FX のクリップで有効にできる</summary>
        public bool CanEnable(Behaviour c) => c.enabled || componentOn.Contains(c);

        /// <summary>描画（パーティクルの ParticleSystemRenderer など）が有効か、FX のクリップで有効にできる。物体を出せるかは見ない</summary>
        public bool CanEnableRenderer(Renderer r) => r.enabled || rendererOn.Contains(r.gameObject);

        /// <summary>パーティクルの Emission が有効か、FX のクリップ（EmissionModule.enabled）で有効にできる</summary>
        public bool CanEmit(ParticleSystem ps) => ps.emission.enabled || emissionOn.Contains(ps.gameObject);

        /// <summary>
        /// 描画以外の部品の曲線（有効の <c>m_Enabled</c> や、コンストレイントの重みなど）が指す部品。道筋が見つからないか、部品が 1 つに決まらなければ null。
        /// <paramref name="clip"/> はその曲線を持つクリップ（差し替えた後のもの）
        /// </summary>
        public Behaviour? ComponentTarget(AnimationClip clip, EditorCurveBinding b)
        {
            var t = Resolve(b.path);
            if (t == null) return null;
            if (b.type != typeof(MonoBehaviour) && typeof(Behaviour).IsAssignableFrom(b.type)) return t.GetComponent(b.type) as Behaviour;
            if (b.type != typeof(MonoBehaviour)) return null;
            if (!ScriptsOf(clip).TryGetValue((b.path, b.propertyName), out var list) || list.Distinct().Count() != 1) return null;
            var script = list[0];
            var type = script.GetClass();
            var hits = t.GetComponents<MonoBehaviour>().Where(c => c != null && (type != null ? c.GetType().FullName == type.FullName : c.GetType().Name == script.name)).ToList();
            return hits.Count == 1 ? hits[0] : null;
        }

        /// <summary>クリップの中の、スクリプトの部品の曲線の道筋と欄の名前ごとのスクリプト（シリアライズされた欄から読む）</summary>
        private Dictionary<(string Path, string Attribute), List<MonoScript>> ScriptsOf(AnimationClip clip)
        {
            if (scripts.TryGetValue(clip, out var map)) return map;
            map = new Dictionary<(string Path, string Attribute), List<MonoScript>>();
            var so = new SerializedObject(clip);
            foreach (var name in new[] { "m_EditorCurves", "m_FloatCurves" })
            {
                var list = so.FindProperty(name);
                if (list == null || list.arraySize == 0) continue;
                for (var i = 0; i < list.arraySize; i++)
                {
                    var e = list.GetArrayElementAtIndex(i);
                    if (!(e.FindPropertyRelative("script")?.objectReferenceValue is MonoScript script)) continue;
                    var attribute = e.FindPropertyRelative("attribute")?.stringValue ?? "";
                    var path = e.FindPropertyRelative("path")?.stringValue ?? "";
                    if (!map.TryGetValue((path, attribute), out var scriptsOnPath)) map[(path, attribute)] = scriptsOnPath = new List<MonoScript>();
                    scriptsOnPath.Add(script);
                }
                // エディター用の曲線があればそれだけを使う（同じ曲線が両方に入っている）
                break;
            }
            scripts[clip] = map;
            return map;
        }

        private void Scan(AnimationClip clip)
        {
            foreach (var b in AnimationUtility.GetCurveBindings(clip))
            {
                var isActive = b.type == typeof(GameObject) && b.propertyName == "m_IsActive";
                var isRenderer = typeof(Renderer).IsAssignableFrom(b.type) && b.propertyName == "m_Enabled";
                var isComponent = !isRenderer && b.propertyName == "m_Enabled" && typeof(Behaviour).IsAssignableFrom(b.type);
                var isEmission = b.type == typeof(ParticleSystem) && b.propertyName == "EmissionModule.enabled";
                if (!isActive && !isRenderer && !isComponent && !isEmission) continue;
                var t = Resolve(b.path);
                var curve = AnimationUtility.GetEditorCurve(clip, b);
                if (t == null || curve == null || !curve.keys.Any(k => k.value >= 0.5f)) continue;
                if (isActive) turnedOn.Add(t);
                else if (isRenderer) rendererOn.Add(t.gameObject);
                else if (isEmission) emissionOn.Add(t.gameObject);
                else if (ComponentTarget(clip, b) is Behaviour c) componentOn.Add(c);
            }
        }

        private void ReadDescriptor(GameObject avatar)
        {
            var descriptor = avatar.GetComponents<Component>().FirstOrDefault(c => c != null && c.GetType().FullName == DescriptorType);
            if (descriptor == null) return;
            var so = new SerializedObject(descriptor);
            if (so.FindProperty("customExpressions")?.boolValue == true)
            {
                Menu = so.FindProperty("expressionsMenu")?.objectReferenceValue;
                Parameters = so.FindProperty("expressionParameters")?.objectReferenceValue;
            }
            if (so.FindProperty("customizeAnimationLayers")?.boolValue != true) return;
            var layers = so.FindProperty("baseAnimationLayers");
            if (layers == null) return;
            for (var i = 0; i < layers.arraySize; i++)
            {
                var layer = layers.GetArrayElementAtIndex(i);
                if (layer.FindPropertyRelative("isDefault")?.boolValue == true) continue;
                var controller = Controller(layer.FindPropertyRelative("animatorController")?.objectReferenceValue as RuntimeAnimatorController);
                switch (layer.FindPropertyRelative("type")?.intValue)
                {
                    case 0:
                        Base = controller;
                        break;
                    case 3:
                        Gesture = controller;
                        break;
                    case FxLayer:
                        Fx = controller;
                        break;
                }
            }
        }

        /// <summary>AnimatorOverrideController なら元のアニメーターを返し、差し替えたクリップを覚える</summary>
        private AnimatorController? Controller(RuntimeAnimatorController? c)
        {
            if (c is AnimatorOverrideController o)
            {
                var pairs = new List<KeyValuePair<AnimationClip, AnimationClip>>();
                o.GetOverrides(pairs);
                foreach (var p in pairs) if (p.Key != null && p.Value != null) overrides[p.Key] = p.Value;
                return o.runtimeAnimatorController as AnimatorController;
            }
            return c as AnimatorController;
        }

        /// <summary><c>path_0x&lt;16 進 1～8 桁&gt;_&lt;文字&gt;</c>（区切りの / を含まない 1 つの名前）の 16 進の値</summary>
        public static bool TryHash(string path, out uint crc)
        {
            crc = 0;
            if (!path.StartsWith("path_0x", StringComparison.Ordinal) || path.IndexOf('/') >= 0) return false;
            var end = path.IndexOf('_', 7);
            if (end < 8 || end > 15) return false;
            return uint.TryParse(path.Substring(7, end - 7), System.Globalization.NumberStyles.HexNumber, null, out crc);
        }

        /// <summary>UTF-8 の CRC32（Unity が道筋の名前に使うものと同じ）</summary>
        public static uint Crc32(string s)
        {
            var crc = 0xFFFFFFFFu;
            foreach (var b in Encoding.UTF8.GetBytes(s))
            {
                crc ^= b;
                for (var k = 0; k < 8; k++) crc = (crc & 1) != 0 ? (crc >> 1) ^ 0xEDB88320u : crc >> 1;
            }
            return ~crc;
        }
    }
}
