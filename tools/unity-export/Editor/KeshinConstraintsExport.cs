using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text;
using UnityEditor;
using UnityEngine;
using UnityEngine.Animations;

/// <summary>
/// アバターの Unity のコンストレイント（位置・回転・拡縮・親・Aim・Look At）を、骨の道筋つきで constraints-unity.json に書く。
/// Keshin の CLI に --constraints で渡すと constraints.json になる。
/// 値は Unity の座標系（左手系）のまま、角度は Unity のオイラー角（度）のまま書く。右手系への変換と、何を入れるかの判断は CLI がする。
/// VRChat Constraints はまだ書かない（数だけ知らせる）。
/// </summary>
public static class KeshinConstraintsExport
{
    public const string FileName = "constraints-unity.json";

    /// <summary>書いたコンストレイントの数と、書かなかった VRChat Constraints の数</summary>
    public static (int Written, int VrcSkipped) Write(GameObject avatar, string path)
    {
        var j = new Json();
        j.Begin('{');
        j.Key("format").Str("keshin-constraints-unity");
        j.Key("version").Num(1);
        j.Key("constraints").Begin('[');
        var written = 0;
        foreach (var c in avatar.GetComponentsInChildren<Behaviour>(true))
        {
            if (c == null || !(c is IConstraint)) continue;
            Constraint(j, avatar.transform, c);
            written++;
        }
        j.End(']');
        j.End('}');
        var vrc = 0;
        foreach (var c in avatar.GetComponentsInChildren<MonoBehaviour>(true))
        {
            if (c != null && c.GetType().FullName.StartsWith("VRC.SDK3.Dynamics.Constraint.Components.", StringComparison.Ordinal)) vrc++;
        }
        File.WriteAllText(path, j.ToString(), new UTF8Encoding(false));
        return (written, vrc);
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

    /// <summary>アバターの根からの道筋。根そのものは空文字。アバターの外にあるときは「!」に続けて名前だけを書く</summary>
    private static string PathOf(Transform t, Transform avatar)
    {
        for (var p = t; p != avatar; p = p.parent)
        {
            if (p == null) return "!" + t.name;
        }
        return AnimationUtility.CalculateTransformPath(t, avatar);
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
