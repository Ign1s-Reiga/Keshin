using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text;
using UnityEditor;
using UnityEngine;
using UnityEngine.Animations;

/// <summary>
/// アバターの Unity のコンストレイントと VRChat Constraints（位置・回転・拡縮・親・Aim・Look At）を、骨の道筋つきで constraints-unity.json に書く。
/// Keshin の CLI に --constraints で渡すと constraints.json になる。
/// 値は Unity の座標系（左手系）のまま、角度は Unity のオイラー角（度）のまま書く。右手系への変換と、何を入れるかの判断は CLI がする。
/// VRChat Constraints は Unity のコンストレイントと同じ形に、VRChat だけの欄（solveInLocalSpace・freezeToWorld・smoothing、
/// Target Transform で別の物体を動かすときの owner）を足して書く。VRChat SDK の型は参照せず、シリアライズされた欄を名前で読む。
/// </summary>
public static class KeshinConstraintsExport
{
    public const string FileName = "constraints-unity.json";

    private const string VrcPrefix = "VRC.SDK3.Dynamics.Constraint.Components.";

    /// <summary>VRChat Constraints の部品は source を 16 個までこの名前の欄に持ち、残りを overflowList に持つ</summary>
    private const int VrcFlatSources = 16;

    /// <summary>書いたコンストレイントの数（Unity のものと VRChat Constraints）</summary>
    public static (int Unity, int Vrc) Write(GameObject avatar, string path)
    {
        var j = new Json();
        j.Begin('{');
        j.Key("format").Str("keshin-constraints-unity");
        j.Key("version").Num(1);
        j.Key("constraints").Begin('[');
        var unity = 0;
        var vrc = 0;
        foreach (var c in avatar.GetComponentsInChildren<Behaviour>(true))
        {
            if (c == null) continue;
            if (c is IConstraint)
            {
                Constraint(j, avatar.transform, c);
                unity++;
            }
            else if (c.GetType().FullName.StartsWith(VrcPrefix, StringComparison.Ordinal) && VrcConstraint(j, avatar.transform, c))
            {
                vrc++;
            }
        }
        j.End(']');
        j.End('}');
        File.WriteAllText(path, j.ToString(), new UTF8Encoding(false));
        return (unity, vrc);
    }

    private static void Constraint(Json j, Transform avatar, Behaviour c)
    {
        var ic = (IConstraint)c;
        j.Begin('{');
        j.Key("type").Str(c switch
        {
            PositionConstraint _ => "position",
            RotationConstraint _ => "rotation",
            ScaleConstraint _ => "scale",
            ParentConstraint _ => "parent",
            AimConstraint _ => "aim",
            LookAtConstraint _ => "lookAt",
            _ => c.GetType().Name,
        });
        j.Key("name").Str(c.gameObject.name);
        j.Key("enabled").Bool(c.enabled);
        j.Key("active").Bool(c.gameObject.activeInHierarchy);
        j.Key("isActive").Bool(ic.constraintActive);
        j.Key("locked").Bool(ic.locked);
        j.Key("node").Str(PathOf(c.transform, avatar));
        j.Key("weight").Num(ic.weight);
        j.Key("sources").Begin('[');
        for (var i = 0; i < ic.sourceCount; i++)
        {
            var s = ic.GetSource(i);
            j.Begin('{');
            if (s.sourceTransform != null) j.Key("node").Str(PathOf(s.sourceTransform, avatar));
            j.Key("weight").Num(s.weight);
            j.End('}');
        }
        j.End(']');
        switch (c)
        {
            case PositionConstraint p:
                j.Key("translationAtRest").Vec(p.translationAtRest);
                j.Key("translationOffset").Vec(p.translationOffset);
                j.Key("translationAxis").Axes(p.translationAxis);
                break;
            case RotationConstraint r:
                j.Key("rotationAtRest").Vec(r.rotationAtRest);
                j.Key("rotationOffset").Vec(r.rotationOffset);
                j.Key("rotationAxis").Axes(r.rotationAxis);
                break;
            case ScaleConstraint s:
                j.Key("scaleAtRest").Vec(s.scaleAtRest);
                j.Key("scaleOffset").Vec(s.scaleOffset);
                j.Key("scalingAxis").Axes(s.scalingAxis);
                break;
            case ParentConstraint p:
                j.Key("translationAtRest").Vec(p.translationAtRest);
                j.Key("rotationAtRest").Vec(p.rotationAtRest);
                j.Key("translationOffsets").Begin('[');
                foreach (var v in p.translationOffsets) j.Vec(v);
                j.End(']');
                j.Key("rotationOffsets").Begin('[');
                foreach (var v in p.rotationOffsets) j.Vec(v);
                j.End(']');
                j.Key("translationAxis").Axes(p.translationAxis);
                j.Key("rotationAxis").Axes(p.rotationAxis);
                break;
            case AimConstraint a:
                j.Key("rotationAtRest").Vec(a.rotationAtRest);
                j.Key("rotationOffset").Vec(a.rotationOffset);
                j.Key("rotationAxis").Axes(a.rotationAxis);
                j.Key("aimVector").Vec(a.aimVector);
                j.Key("upVector").Vec(a.upVector);
                j.Key("worldUpType").Str(a.worldUpType.ToString());
                j.Key("worldUpVector").Vec(a.worldUpVector);
                if (a.worldUpObject != null) j.Key("worldUpObject").Str(PathOf(a.worldUpObject, avatar));
                break;
            case LookAtConstraint l:
                j.Key("rotationAtRest").Vec(l.rotationAtRest);
                j.Key("rotationOffset").Vec(l.rotationOffset);
                j.Key("roll").Num(l.roll);
                j.Key("useUpObject").Bool(l.useUpObject);
                if (l.worldUpObject != null) j.Key("worldUpObject").Str(PathOf(l.worldUpObject, avatar));
                break;
        }
        j.End('}');
    }

    /// <summary>VRChat Constraints の部品 1 つ。知らない種類なら書かずに偽</summary>
    private static bool VrcConstraint(Json j, Transform avatar, Behaviour c)
    {
        string type;
        switch (c.GetType().FullName.Substring(VrcPrefix.Length))
        {
            case "VRCPositionConstraint": type = "position"; break;
            case "VRCRotationConstraint": type = "rotation"; break;
            case "VRCScaleConstraint": type = "scale"; break;
            case "VRCParentConstraint": type = "parent"; break;
            case "VRCAimConstraint": type = "aim"; break;
            case "VRCLookAtConstraint": type = "lookAt"; break;
            default: return false;
        }
        var so = new SerializedObject(c);
        SerializedProperty P(string name) => so.FindProperty(name) ?? throw new Exception($"KESHIN: VRChat Constraints の部品に {name} の欄がありません（VRChat SDK の版が想定と違います）");
        var target = P("TargetTransform").objectReferenceValue as Transform;
        var node = target != null ? target : c.transform;
        var sources = new List<SerializedProperty>();
        var total = P("Sources.totalLength").intValue;
        var overflow = P("Sources.overflowList");
        for (var i = 0; i < total; i++)
        {
            if (i < VrcFlatSources) sources.Add(P($"Sources.source{i}"));
            else if (i - VrcFlatSources < overflow.arraySize) sources.Add(overflow.GetArrayElementAtIndex(i - VrcFlatSources));
        }
        SerializedProperty S(SerializedProperty s, string name) => s.FindPropertyRelative(name) ?? throw new Exception($"KESHIN: VRChat Constraints の source に {name} の欄がありません（VRChat SDK の版が想定と違います）");
        j.Begin('{');
        j.Key("type").Str(type);
        j.Key("name").Str(c.gameObject.name);
        j.Key("enabled").Bool(c.enabled);
        j.Key("active").Bool(c.gameObject.activeInHierarchy);
        j.Key("isActive").Bool(P("IsActive").boolValue);
        j.Key("locked").Bool(P("Locked").boolValue);
        j.Key("node").Str(PathOf(node, avatar));
        if (node != c.transform) j.Key("owner").Str(PathOf(c.transform, avatar));
        j.Key("weight").Num(P("GlobalWeight").floatValue);
        j.Key("sources").Begin('[');
        foreach (var s in sources)
        {
            j.Begin('{');
            if (S(s, "SourceTransform").objectReferenceValue is Transform t) j.Key("node").Str(PathOf(t, avatar));
            j.Key("weight").Num(S(s, "Weight").floatValue);
            j.End('}');
        }
        j.End(']');
        j.Key("solveInLocalSpace").Bool(P("SolveInLocalSpace").boolValue);
        j.Key("freezeToWorld").Bool(P("FreezeToWorld").boolValue);
        j.Key("smoothing").Num(P("SmoothingFactor").floatValue);
        void Axes3(string key, string prefix) => j.Key(key).Begin('[').Bool(P(prefix + "X").boolValue).Bool(P(prefix + "Y").boolValue).Bool(P(prefix + "Z").boolValue).End(']');
        switch (type)
        {
            case "position":
                j.Key("translationAtRest").Vec(P("PositionAtRest").vector3Value);
                j.Key("translationOffset").Vec(P("PositionOffset").vector3Value);
                Axes3("translationAxis", "AffectsPosition");
                break;
            case "rotation":
                j.Key("rotationAtRest").Vec(P("RotationAtRest").vector3Value);
                j.Key("rotationOffset").Vec(P("RotationOffset").vector3Value);
                Axes3("rotationAxis", "AffectsRotation");
                break;
            case "scale":
                j.Key("scaleAtRest").Vec(P("ScaleAtRest").vector3Value);
                j.Key("scaleOffset").Vec(P("ScaleOffset").vector3Value);
                Axes3("scalingAxis", "AffectsScale");
                break;
            case "parent":
                j.Key("translationAtRest").Vec(P("PositionAtRest").vector3Value);
                j.Key("rotationAtRest").Vec(P("RotationAtRest").vector3Value);
                j.Key("translationOffsets").Begin('[');
                foreach (var s in sources) j.Vec(S(s, "ParentPositionOffset").vector3Value);
                j.End(']');
                j.Key("rotationOffsets").Begin('[');
                foreach (var s in sources) j.Vec(S(s, "ParentRotationOffset").vector3Value);
                j.End(']');
                Axes3("translationAxis", "AffectsPosition");
                Axes3("rotationAxis", "AffectsRotation");
                break;
            case "aim":
                j.Key("rotationAtRest").Vec(P("RotationAtRest").vector3Value);
                j.Key("rotationOffset").Vec(P("RotationOffset").vector3Value);
                Axes3("rotationAxis", "AffectsRotation");
                j.Key("aimVector").Vec(P("AimAxis").vector3Value);
                j.Key("upVector").Vec(P("UpAxis").vector3Value);
                // 名前は Unity の Aim Constraint の WorldUpType と同じ（SceneUp・ObjectUp・ObjectRotationUp・Vector・None）
                var worldUp = P("WorldUp");
                j.Key("worldUpType").Str(worldUp.enumValueIndex >= 0 && worldUp.enumValueIndex < worldUp.enumNames.Length ? worldUp.enumNames[worldUp.enumValueIndex] : worldUp.intValue.ToString());
                j.Key("worldUpVector").Vec(P("WorldUpVector").vector3Value);
                if (P("WorldUpTransform").objectReferenceValue is Transform up) j.Key("worldUpObject").Str(PathOf(up, avatar));
                break;
            case "lookAt":
                j.Key("rotationAtRest").Vec(P("RotationAtRest").vector3Value);
                j.Key("rotationOffset").Vec(P("RotationOffset").vector3Value);
                j.Key("roll").Num(P("Roll").floatValue);
                j.Key("useUpObject").Bool(P("UseUpTransform").boolValue);
                if (P("WorldUpTransform").objectReferenceValue is Transform lookUp) j.Key("worldUpObject").Str(PathOf(lookUp, avatar));
                break;
        }
        j.End('}');
        return true;
    }

    /// <summary>骨の道筋（<see cref="KeshinPaths"/>）。アバターの外にあるときは「!」に続けて名前だけを書く</summary>
    private static string PathOf(Transform t, Transform avatar) => KeshinPaths.Of(t, avatar) ?? "!" + t.name;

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

        public Json Num(float f)
        {
            Separate();
            sb.Append(float.IsNaN(f) || float.IsInfinity(f) ? "null" : f.ToString("R", CultureInfo.InvariantCulture));
            return this;
        }

        public Json Vec(Vector3 v) => Begin('[').Num(v.x).Num(v.y).Num(v.z).End(']');

        public Json Axes(Axis a) => Begin('[').Bool((a & Axis.X) != 0).Bool((a & Axis.Y) != 0).Bool((a & Axis.Z) != 0).End(']');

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
