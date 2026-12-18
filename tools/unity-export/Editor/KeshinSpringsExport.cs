using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Reflection;
using System.Text;
using UnityEditor;
using UnityEngine;

/// <summary>
/// アバターの PhysBone とそのコライダーを、骨の道筋（アバターの根からの名前を / でつないだもの）つきで
/// springs-unity.json に書く。Keshin の CLI に --springs で渡すと springs.json になる。
/// <para>
/// 値は Unity の座標系（左手系）のまま、欄の番号（enum の値）もそのまま書く。右手系への変換と、
/// 何を入れるか（無効なもの、glb に無い骨）の判断は CLI がする。
/// VRChat SDK の型は参照せず、シリアライズされた欄を名前で読む。
/// アバター記述子の手と指のコライダーも書く（Automatic のものは記述子の値を埋め直すので、書き出し用に置いた複製を渡す）。
/// </para>
/// </summary>
public static class KeshinSpringsExport
{
    public const string FileName = "springs-unity.json";

    private const string PhysBoneType = "VRC.SDK3.Dynamics.PhysBone.Components.VRCPhysBone";
    private const string ColliderType = "VRC.SDK3.Dynamics.PhysBone.Components.VRCPhysBoneCollider";
    private const string DescriptorType = "VRC.SDK3.Avatars.Components.VRCAvatarDescriptor";

    /// <summary>記述子の手と指のコライダーの欄（collider_ の後ろ）</summary>
    private static readonly string[] HandNames =
    {
        "handL", "handR", "fingerIndexL", "fingerIndexR", "fingerMiddleL", "fingerMiddleR", "fingerRingL", "fingerRingR", "fingerLittleL", "fingerLittleR",
    };

    /// <summary>数値と、鎖の位置ごとの倍率の曲線（`&lt;名前&gt;Curve`）を持つ欄</summary>
    private static readonly string[] Values =
    {
        "pull", "spring", "stiffness", "gravity", "gravityFalloff", "immobile", "radius",
        "maxAngleX", "maxAngleZ", "maxStretch", "maxSquish", "stretchMotion",
    };

    /// <summary>書いた PhysBone とコライダーの数</summary>
    public static (int Springs, int Colliders) Write(GameObject avatar, string path)
    {
        var springs = new List<MonoBehaviour>();
        var colliders = new List<MonoBehaviour>();
        foreach (var c in avatar.GetComponentsInChildren<MonoBehaviour>(true))
        {
            if (c == null) continue;
            var type = c.GetType().FullName;
            if (type == PhysBoneType) springs.Add(c);
            else if (type == ColliderType) colliders.Add(c);
        }
        var colliderIndex = new Dictionary<UnityEngine.Object, int>();
        for (var i = 0; i < colliders.Count; i++) colliderIndex[colliders[i]] = i;

        var j = new Json();
        j.Begin('{');
        j.Key("format").Str("keshin-springs-unity");
        j.Key("version").Num(1);
        j.Key("springs").Begin('[');
        foreach (var c in springs) Spring(j, avatar.transform, c, colliderIndex);
        j.End(']');
        j.Key("colliders").Begin('[');
        foreach (var c in colliders) Collider(j, avatar.transform, c);
        j.End(']');
        Hands(j, avatar);
        j.End('}');
        File.WriteAllText(path, j.ToString(), new UTF8Encoding(false));
        return (springs.Count, colliders.Count);
    }

    private static void Spring(Json j, Transform avatar, MonoBehaviour c, Dictionary<UnityEngine.Object, int> colliderIndex)
    {
        var so = new SerializedObject(c);
        SerializedProperty P(string name) => Prop(so, name, "PhysBone");
        var root = P("rootTransform").objectReferenceValue as Transform;
        j.Begin('{');
        j.Key("name").Str(c.gameObject.name);
        j.Key("enabled").Bool(c.enabled);
        j.Key("active").Bool(c.gameObject.activeInHierarchy);
        j.Key("version").Num(Int(P("version")));
        j.Key("integrationType").Num(Int(P("integrationType")));
        j.Key("root").Str(PathOf(root != null ? root : c.transform, avatar));
        j.Key("ignore").Begin('[');
        var ignore = P("ignoreTransforms");
        for (var i = 0; i < ignore.arraySize; i++)
        {
            if (ignore.GetArrayElementAtIndex(i).objectReferenceValue is Transform t) j.Str(PathOf(t, avatar));
        }
        j.End(']');
        j.Key("ignoreOtherPhysBones").Bool(P("ignoreOtherPhysBones").boolValue);
        j.Key("endpointPosition").Vec(P("endpointPosition").vector3Value);
        j.Key("multiChildType").Num(Int(P("multiChildType")));
        foreach (var name in Values) Value(j, so, name);
        j.Key("immobileType").Num(Int(P("immobileType")));
        j.Key("limitType").Num(Int(P("limitType")));
        j.Key("limitRotation").Vec(P("limitRotation").vector3Value);
        foreach (var axis in new[] { "X", "Y", "Z" }) Curve(j, P("limitRotation" + axis + "Curve"), "limitRotation" + axis + "Curve");
        j.Key("allowCollision").Num(Int(P("allowCollision")));
        Filter(j, so, "collisionFilter");
        j.Key("colliders").Begin('[');
        var list = P("colliders");
        for (var i = 0; i < list.arraySize; i++)
        {
            var target = list.GetArrayElementAtIndex(i).objectReferenceValue;
            if (target != null && colliderIndex.TryGetValue(target, out var index)) j.Num(index);
        }
        j.End(']');
        j.Key("allowGrabbing").Num(Int(P("allowGrabbing")));
        Filter(j, so, "grabFilter");
        j.Key("allowPosing").Num(Int(P("allowPosing")));
        Filter(j, so, "poseFilter");
        j.Key("snapToHand").Bool(P("snapToHand").boolValue);
        j.Key("grabMovement").Num(P("grabMovement").floatValue);
        j.Key("isAnimated").Bool(P("isAnimated").boolValue);
        j.Key("resetWhenDisabled").Bool(P("resetWhenDisabled").boolValue);
        j.Key("parameter").Str(P("parameter").stringValue ?? "");
        j.End('}');
    }

    private static void Collider(Json j, Transform avatar, MonoBehaviour c)
    {
        var so = new SerializedObject(c);
        SerializedProperty P(string name) => Prop(so, name, "コライダー");
        var root = P("rootTransform").objectReferenceValue as Transform;
        j.Begin('{');
        j.Key("name").Str(c.gameObject.name);
        j.Key("enabled").Bool(c.enabled);
        j.Key("active").Bool(c.gameObject.activeInHierarchy);
        j.Key("node").Str(PathOf(root != null ? root : c.transform, avatar));
        j.Key("shapeType").Num(Int(P("shapeType")));
        j.Key("radius").Num(P("radius").floatValue);
        j.Key("height").Num(P("height").floatValue);
        j.Key("position").Vec(P("position").vector3Value);
        var q = P("rotation").quaternionValue;
        j.Key("rotation").Begin('[').Num(q.x).Num(q.y).Num(q.z).Num(q.w).End(']');
        j.Key("insideBounds").Bool(P("insideBounds").boolValue);
        j.Key("bonesAsSpheres").Bool(P("bonesAsSpheres").boolValue);
        j.Key("globalCollision").Num(Int(P("globalCollision")));
        j.End('}');
    }

    /// <summary>
    /// アバター記述子の手と指のコライダー。Automatic のものは、記述子の公開の関数 UpdateAutoColliders に値を埋めさせてから読む
    /// （VRChat のクライアントが使う値と同じにするため）。記述子が無ければ書かない
    /// </summary>
    private static void Hands(Json j, GameObject avatar)
    {
        MonoBehaviour descriptor = null;
        foreach (var c in avatar.GetComponents<MonoBehaviour>())
        {
            if (c != null && c.GetType().FullName == DescriptorType)
            {
                descriptor = c;
                break;
            }
        }
        if (descriptor == null) return;
        var update = descriptor.GetType().GetMethod("UpdateAutoColliders", BindingFlags.Public | BindingFlags.Instance, null, Type.EmptyTypes, null)
            ?? throw new Exception("KESHIN: アバター記述子に UpdateAutoColliders がありません（VRChat SDK の版が想定と違います）");
        update.Invoke(descriptor, null);
        var so = new SerializedObject(descriptor);
        j.Key("handColliders").Begin('[');
        foreach (var name in HandNames)
        {
            var p = Prop(so, "collider_" + name, "アバター記述子");
            SerializedProperty F(string field) => p.FindPropertyRelative(field) ?? throw new Exception($"KESHIN: アバター記述子の collider_{name} に {field} の欄がありません（VRChat SDK の版が想定と違います）");
            var t = F("transform").objectReferenceValue as Transform;
            j.Begin('{');
            j.Key("name").Str(name);
            j.Key("state").Num(Int(F("state")));
            j.Key("node").Str(t != null ? PathOf(t, avatar.transform) : "");
            j.Key("radius").Num(F("radius").floatValue);
            j.Key("height").Num(F("height").floatValue);
            j.Key("position").Vec(F("position").vector3Value);
            var q = F("rotation").quaternionValue;
            j.Key("rotation").Begin('[').Num(q.x).Num(q.y).Num(q.z).Num(q.w).End(']');
            j.End('}');
        }
        j.End(']');
    }

    private static SerializedProperty Prop(SerializedObject so, string name, string what) =>
        so.FindProperty(name) ?? throw new Exception($"KESHIN: {what}に {name} の欄がありません（VRChat SDK の版が想定と違います）");

    /// <summary>enum・整数・真偽を整数で（古い SDK の真偽の欄は 0 か 1）</summary>
    private static int Int(SerializedProperty p) => p.propertyType == SerializedPropertyType.Boolean ? (p.boolValue ? 1 : 0) : p.intValue;

    private static void Value(Json j, SerializedObject so, string name)
    {
        j.Key(name).Num(Prop(so, name, "PhysBone").floatValue);
        Curve(j, Prop(so, name + "Curve", "PhysBone"), name + "Curve");
    }

    /// <summary>キーがあれば (位置, 値, 入りの傾き, 出の傾き) を並べて書く。重み付きの傾きは使わない</summary>
    private static void Curve(Json j, SerializedProperty p, string key)
    {
        var curve = p.animationCurveValue;
        if (curve == null || curve.length == 0) return;
        j.Key(key).Begin('[');
        foreach (var k in curve.keys) j.Num(k.time).Num(k.value).Num(k.inTangent).Num(k.outTangent);
        j.End(']');
    }

    /// <summary>「Other」を選んだときの相手の絞り込み</summary>
    private static void Filter(Json j, SerializedObject so, string name)
    {
        var p = so.FindProperty(name);
        if (p == null) return;
        j.Key(name).Begin('{');
        var self = p.FindPropertyRelative("allowSelf");
        var others = p.FindPropertyRelative("allowOthers");
        if (self != null) j.Key("allowSelf").Bool(self.boolValue);
        if (others != null) j.Key("allowOthers").Bool(others.boolValue);
        j.End('}');
    }

    /// <summary>アバターの根からの道筋。根そのものは空文字</summary>
    private static string PathOf(Transform t, Transform avatar)
    {
        return KeshinPaths.Of(t, avatar) ?? throw new Exception($"KESHIN: {t.name} がアバターの外にあります");
    }

    /// <summary>区切りのカンマだけを面倒みる、書くだけの JSON</summary>
    private sealed class Json
    {
        private readonly StringBuilder sb = new StringBuilder();
        private readonly Stack<bool> empty = new Stack<bool>();
        private bool afterKey;

        public Json Begin(char open)
        {
            Separate();
            sb.Append(open);
            empty.Push(true);
            return this;
        }

        public Json End(char close)
        {
            empty.Pop();
            sb.Append(close);
            return this;
        }

        public Json Key(string key)
        {
            Separate();
            Quote(key);
            sb.Append(':');
            afterKey = true;
            return this;
        }

        public Json Str(string s)
        {
            Separate();
            Quote(s);
            return this;
        }

        public Json Bool(bool b)
        {
            Separate();
            sb.Append(b ? "true" : "false");
            return this;
        }

        public Json Num(int i)
        {
            Separate();
            sb.Append(i.ToString(CultureInfo.InvariantCulture));
            return this;
        }

        /// <summary>無限大と NaN は null（曲線の段差の傾き）</summary>
        public Json Num(float f)
        {
            Separate();
            sb.Append(float.IsNaN(f) || float.IsInfinity(f) ? "null" : f.ToString("R", CultureInfo.InvariantCulture));
            return this;
        }

        public Json Vec(Vector3 v) => Begin('[').Num(v.x).Num(v.y).Num(v.z).End(']');

        public override string ToString() => sb.ToString();

        private void Separate()
        {
            if (afterKey)
            {
                afterKey = false;
                return;
            }
            if (empty.Count == 0) return;
            if (empty.Peek())
            {
                empty.Pop();
                empty.Push(false);
            }
            else
            {
                sb.Append(',');
            }
        }

        private void Quote(string s)
        {
            sb.Append('"');
            foreach (var ch in s)
            {
                switch (ch)
                {
                    case '"': sb.Append("\\\""); break;
                    case '\\': sb.Append("\\\\"); break;
                    case '\n': sb.Append("\\n"); break;
                    case '\r': sb.Append("\\r"); break;
                    case '\t': sb.Append("\\t"); break;
                    default:
                        if (ch < 0x20) sb.Append("\\u").Append(((int)ch).ToString("x4", CultureInfo.InvariantCulture));
                        else sb.Append(ch);
                        break;
                }
            }
            sb.Append('"');
        }
    }
}
