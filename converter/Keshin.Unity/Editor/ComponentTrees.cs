using System;
using System.Collections.Generic;
using System.Reflection;
using Keshin.Format.Import;
using UnityEditor;
using UnityEngine;
using UnityEngine.Animations;

namespace Keshin.Unity
{
    /// <summary>値の木のオブジェクト</summary>
    internal sealed class Tree : Dictionary<string, object?>
    {
    }

    /// <summary>
    /// PhysBone とそのコライダー、Unity のコンストレイントと VRChat Constraints を、Keshin.Format の <see cref="UnitySprings"/>・<see cref="UnityConstraints"/> が読む値の木にする。
    /// 木の形は、変換ツールの --springs・--constraints が読む JSON と同じ（値は Unity の座標系のまま。右手系への直しは Keshin.Format がする）。
    /// VRChat SDK の型は参照せず、シリアライズされた欄を名前で読む。
    /// canShow を渡すと、隠れている物体でもそれが真なら（FX のクリップで出せるなら）表示中として書く。
    /// canEnable を渡すと、無効な PhysBone・コライダー・コンストレイントでもそれが真なら（FX のクリップで有効にできるなら）canEnable を書く
    /// </summary>
    internal static class ComponentTrees
    {
        private const string PhysBoneType = "VRC.SDK3.Dynamics.PhysBone.Components.VRCPhysBone";
        private const string ColliderType = "VRC.SDK3.Dynamics.PhysBone.Components.VRCPhysBoneCollider";
        private const string DescriptorType = "VRC.SDK3.Avatars.Components.VRCAvatarDescriptor";
        private const string VrcConstraintPrefix = "VRC.SDK3.Dynamics.Constraint.Components.";

        /// <summary>数値と、鎖の位置ごとの倍率の曲線（`&lt;名前&gt;Curve`）を持つ欄</summary>
        private static readonly string[] Values =
        {
            "pull", "spring", "stiffness", "gravity", "gravityFalloff", "immobile", "radius",
            "maxAngleX", "maxAngleZ", "maxStretch", "maxSquish", "stretchMotion",
        };

        /// <summary>
        /// <paramref name="components"/> を渡すと、木の springs と同じ順に PhysBone の部品を入れる（<paramref name="colliderComponents"/> には colliders と同じ順にコライダーの部品）。
        /// アバター記述子の手と指のコライダーも入れる（Automatic のものは記述子の値を埋め直すので、<paramref name="avatar"/> は書き出し用の複製を渡す）
        /// </summary>
        public static Tree Springs(GameObject avatar, Func<GameObject, bool>? canShow = null, Func<Behaviour, bool>? canEnable = null, List<MonoBehaviour>? components = null, List<MonoBehaviour>? colliderComponents = null)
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
            var springList = new List<object?>();
            foreach (var c in springs) springList.Add(Spring(avatar.transform, c, colliderIndex, canShow, canEnable));
            components?.AddRange(springs);
            colliderComponents?.AddRange(colliders);
            var colliderList = new List<object?>();
            foreach (var c in colliders) colliderList.Add(Collider(avatar.transform, c, canShow, canEnable));
            var tree = new Tree { ["format"] = UnitySprings.Format, ["version"] = 1, ["springs"] = springList, ["colliders"] = colliderList };
            if (Hands(avatar) is { } hands) tree["handColliders"] = hands;
            return tree;
        }

        /// <summary>
        /// アバター記述子の手と指のコライダー。Automatic のものは、記述子の公開の関数 UpdateAutoColliders に値を埋めさせてから読む
        /// （VRChat のクライアントが使う値と同じにするため）。記述子が無ければ null
        /// </summary>
        private static List<object?>? Hands(GameObject avatar)
        {
            MonoBehaviour? descriptor = null;
            foreach (var c in avatar.GetComponents<MonoBehaviour>())
            {
                if (c != null && c.GetType().FullName == DescriptorType)
                {
                    descriptor = c;
                    break;
                }
            }
            if (descriptor == null) return null;
            var update = descriptor.GetType().GetMethod("UpdateAutoColliders", BindingFlags.Public | BindingFlags.Instance, null, Type.EmptyTypes, null)
                ?? throw new ExportException("アバター記述子に UpdateAutoColliders がありません（VRChat SDK の版が想定と違います）");
            update.Invoke(descriptor, null);
            var so = new SerializedObject(descriptor);
            var list = new List<object?>();
            foreach (var name in Keshin.Format.Model.HandCollider.Names)
            {
                var p = Prop(so, "collider_" + name, "アバター記述子");
                SerializedProperty F(string field) => p.FindPropertyRelative(field) ?? throw new ExportException($"アバター記述子の collider_{name} に {field} の欄がありません（VRChat SDK の版が想定と違います）");
                var t = F("transform").objectReferenceValue as Transform;
                var q = F("rotation").quaternionValue;
                list.Add(new Tree
                {
                    ["name"] = name,
                    ["state"] = Int(F("state")),
                    ["node"] = t != null ? TransformPaths.OrOutside(t, avatar.transform) : "",
                    ["radius"] = F("radius").floatValue,
                    ["height"] = F("height").floatValue,
                    ["position"] = Vec(F("position").vector3Value),
                    ["rotation"] = new List<object?> { q.x, q.y, q.z, q.w },
                });
            }
            return list;
        }

        private static bool Active(GameObject go, Func<GameObject, bool>? canShow) => go.activeInHierarchy || (canShow != null && canShow(go));

        private static Tree Spring(Transform avatar, MonoBehaviour c, Dictionary<UnityEngine.Object, int> colliderIndex, Func<GameObject, bool>? canShow, Func<Behaviour, bool>? canEnable)
        {
            var so = new SerializedObject(c);
            SerializedProperty P(string name) => Prop(so, name, "PhysBone");
            var root = P("rootTransform").objectReferenceValue as Transform;
            var ignore = new List<object?>();
            var ignoreList = P("ignoreTransforms");
            for (var i = 0; i < ignoreList.arraySize; i++)
            {
                if (ignoreList.GetArrayElementAtIndex(i).objectReferenceValue is Transform t) ignore.Add(TransformPaths.OrOutside(t, avatar));
            }
            var colliders = new List<object?>();
            var list = P("colliders");
            for (var i = 0; i < list.arraySize; i++)
            {
                var target = list.GetArrayElementAtIndex(i).objectReferenceValue;
                if (target != null && colliderIndex.TryGetValue(target, out var index)) colliders.Add(index);
            }
            var o = new Tree
            {
                ["name"] = c.gameObject.name,
                ["enabled"] = c.enabled,
                ["active"] = Active(c.gameObject, canShow),
                ["canEnable"] = !c.enabled && canEnable != null && canEnable(c),
                ["version"] = Int(P("version")),
                ["integrationType"] = Int(P("integrationType")),
                ["root"] = TransformPaths.OrOutside(root != null ? root : c.transform, avatar),
                ["owner"] = TransformPaths.OrOutside(c.transform, avatar),
                ["ignore"] = ignore,
                ["ignoreOtherPhysBones"] = P("ignoreOtherPhysBones").boolValue,
                ["endpointPosition"] = Vec(P("endpointPosition").vector3Value),
                ["multiChildType"] = Int(P("multiChildType")),
                ["immobileType"] = Int(P("immobileType")),
                ["limitType"] = Int(P("limitType")),
                ["limitRotation"] = Vec(P("limitRotation").vector3Value),
                ["allowCollision"] = Int(P("allowCollision")),
                ["colliders"] = colliders,
                ["allowGrabbing"] = Int(P("allowGrabbing")),
                ["allowPosing"] = Int(P("allowPosing")),
                ["snapToHand"] = P("snapToHand").boolValue,
                ["grabMovement"] = P("grabMovement").floatValue,
                ["isAnimated"] = P("isAnimated").boolValue,
                ["resetWhenDisabled"] = P("resetWhenDisabled").boolValue,
                ["parameter"] = P("parameter").stringValue ?? "",
            };
            foreach (var name in Values)
            {
                o[name] = P(name).floatValue;
                Curve(o, P(name + "Curve"), name + "Curve");
            }
            foreach (var axis in new[] { "X", "Y", "Z" }) Curve(o, P("limitRotation" + axis + "Curve"), "limitRotation" + axis + "Curve");
            Filter(o, so, "collisionFilter");
            Filter(o, so, "grabFilter");
            Filter(o, so, "poseFilter");
            return o;
        }

        private static Tree Collider(Transform avatar, MonoBehaviour c, Func<GameObject, bool>? canShow, Func<Behaviour, bool>? canEnable)
        {
            var so = new SerializedObject(c);
            SerializedProperty P(string name) => Prop(so, name, "コライダー");
            var root = P("rootTransform").objectReferenceValue as Transform;
            var q = P("rotation").quaternionValue;
            return new Tree
            {
                ["name"] = c.gameObject.name,
                ["enabled"] = c.enabled,
                ["canEnable"] = !c.enabled && canEnable != null && canEnable(c),
                ["active"] = Active(c.gameObject, canShow),
                ["node"] = TransformPaths.OrOutside(root != null ? root : c.transform, avatar),
                ["shapeType"] = Int(P("shapeType")),
                ["radius"] = P("radius").floatValue,
                ["height"] = P("height").floatValue,
                ["position"] = Vec(P("position").vector3Value),
                ["rotation"] = new List<object?> { q.x, q.y, q.z, q.w },
                ["insideBounds"] = P("insideBounds").boolValue,
                ["bonesAsSpheres"] = P("bonesAsSpheres").boolValue,
                ["globalCollision"] = Int(P("globalCollision")),
            };
        }

        /// <summary>VRChat Constraints の部品は source を 16 個までこの名前の欄に持ち、残りを overflowList に持つ</summary>
        private const int VrcFlatSources = 16;

        /// <summary>
        /// Unity のコンストレイントと VRChat Constraints を、階層の順に並べる。VRChat Constraints は Unity のコンストレイントと同じ形の木に、
        /// VRChat だけの欄（solveInLocalSpace・freezeToWorld・smoothing、Target Transform で別の物体を動かすときの owner）を足す。
        /// <paramref name="components"/> を渡すと、木の constraints と同じ順にコンストレイントの部品を入れる
        /// </summary>
        public static Tree Constraints(GameObject avatar, Func<GameObject, bool>? canShow = null, Func<Behaviour, bool>? canEnable = null, List<Behaviour>? components = null)
        {
            var list = new List<object?>();
            foreach (var c in avatar.GetComponentsInChildren<Behaviour>(true))
            {
                if (c == null) continue;
                Tree? tree;
                if (c is IConstraint) tree = Constraint(avatar.transform, c, canShow);
                else
                {
                    var type = c.GetType().FullName!;
                    if (!type.StartsWith(VrcConstraintPrefix, StringComparison.Ordinal)) continue;
                    tree = VrcConstraint(avatar.transform, c, type.Substring(VrcConstraintPrefix.Length), canShow);
                }
                if (tree == null) continue;
                tree["canEnable"] = !c.enabled && canEnable != null && canEnable(c);
                list.Add(tree);
                components?.Add(c);
            }
            return new Tree { ["format"] = UnityConstraints.Format, ["version"] = 1, ["constraints"] = list };
        }

        private static Tree Constraint(Transform avatar, Behaviour c, Func<GameObject, bool>? canShow)
        {
            var ic = (IConstraint)c;
            var sources = new List<object?>();
            for (var i = 0; i < ic.sourceCount; i++)
            {
                var s = ic.GetSource(i);
                var so = new Tree { ["weight"] = s.weight };
                if (s.sourceTransform != null) so["node"] = TransformPaths.OrOutside(s.sourceTransform, avatar);
                sources.Add(so);
            }
            var o = new Tree
            {
                ["type"] = c switch
                {
                    PositionConstraint _ => "position",
                    RotationConstraint _ => "rotation",
                    ScaleConstraint _ => "scale",
                    ParentConstraint _ => "parent",
                    AimConstraint _ => "aim",
                    LookAtConstraint _ => "lookAt",
                    _ => c.GetType().Name,
                },
                ["name"] = c.gameObject.name,
                ["enabled"] = c.enabled,
                ["active"] = Active(c.gameObject, canShow),
                ["isActive"] = ic.constraintActive,
                ["locked"] = ic.locked,
                ["node"] = TransformPaths.OrOutside(c.transform, avatar),
                ["weight"] = ic.weight,
                ["sources"] = sources,
            };
            switch (c)
            {
                case PositionConstraint p:
                    o["translationAtRest"] = Vec(p.translationAtRest);
                    o["translationOffset"] = Vec(p.translationOffset);
                    o["translationAxis"] = Axes(p.translationAxis);
                    break;
                case RotationConstraint r:
                    o["rotationAtRest"] = Vec(r.rotationAtRest);
                    o["rotationOffset"] = Vec(r.rotationOffset);
                    o["rotationAxis"] = Axes(r.rotationAxis);
                    break;
                case ScaleConstraint s:
                    o["scaleAtRest"] = Vec(s.scaleAtRest);
                    o["scaleOffset"] = Vec(s.scaleOffset);
                    o["scalingAxis"] = Axes(s.scalingAxis);
                    break;
                case ParentConstraint p:
                    o["translationAtRest"] = Vec(p.translationAtRest);
                    o["rotationAtRest"] = Vec(p.rotationAtRest);
                    var positions = new List<object?>();
                    foreach (var v in p.translationOffsets) positions.Add(Vec(v));
                    o["translationOffsets"] = positions;
                    var rotations = new List<object?>();
                    foreach (var v in p.rotationOffsets) rotations.Add(Vec(v));
                    o["rotationOffsets"] = rotations;
                    o["translationAxis"] = Axes(p.translationAxis);
                    o["rotationAxis"] = Axes(p.rotationAxis);
                    break;
                case AimConstraint a:
                    o["rotationAtRest"] = Vec(a.rotationAtRest);
                    o["rotationOffset"] = Vec(a.rotationOffset);
                    o["rotationAxis"] = Axes(a.rotationAxis);
                    o["aimVector"] = Vec(a.aimVector);
                    o["upVector"] = Vec(a.upVector);
                    o["worldUpType"] = a.worldUpType.ToString();
                    o["worldUpVector"] = Vec(a.worldUpVector);
                    if (a.worldUpObject != null) o["worldUpObject"] = TransformPaths.OrOutside(a.worldUpObject, avatar);
                    break;
                case LookAtConstraint l:
                    o["rotationAtRest"] = Vec(l.rotationAtRest);
                    o["rotationOffset"] = Vec(l.rotationOffset);
                    o["roll"] = l.roll;
                    o["useUpObject"] = l.useUpObject;
                    if (l.worldUpObject != null) o["worldUpObject"] = TransformPaths.OrOutside(l.worldUpObject, avatar);
                    break;
            }
            return o;
        }

        /// <summary>VRChat Constraints の部品 1 つ。知らない種類なら null</summary>
        private static Tree? VrcConstraint(Transform avatar, Behaviour c, string kind, Func<GameObject, bool>? canShow)
        {
            var type = kind switch
            {
                "VRCPositionConstraint" => "position",
                "VRCRotationConstraint" => "rotation",
                "VRCScaleConstraint" => "scale",
                "VRCParentConstraint" => "parent",
                "VRCAimConstraint" => "aim",
                "VRCLookAtConstraint" => "lookAt",
                _ => null,
            };
            if (type == null) return null;
            var so = new SerializedObject(c);
            SerializedProperty P(string name) => Prop(so, name, "VRChat Constraints の部品");
            var target = P("TargetTransform").objectReferenceValue as Transform;
            var node = target != null ? target : c.transform;
            var sources = new List<object?>();
            var positions = new List<object?>();
            var rotations = new List<object?>();
            var total = P("Sources.totalLength").intValue;
            var overflow = P("Sources.overflowList");
            for (var i = 0; i < total; i++)
            {
                SerializedProperty s;
                if (i < VrcFlatSources) s = P($"Sources.source{i}");
                else if (i - VrcFlatSources < overflow.arraySize) s = overflow.GetArrayElementAtIndex(i - VrcFlatSources);
                else break;
                SerializedProperty S(string name) => s.FindPropertyRelative(name) ?? throw new ExportException($"VRChat Constraints の source に {name} の欄がありません（VRChat SDK の版が想定と違います）");
                var source = new Tree { ["weight"] = S("Weight").floatValue };
                if (S("SourceTransform").objectReferenceValue is Transform t) source["node"] = TransformPaths.OrOutside(t, avatar);
                sources.Add(source);
                positions.Add(Vec(S("ParentPositionOffset").vector3Value));
                rotations.Add(Vec(S("ParentRotationOffset").vector3Value));
            }
            var o = new Tree
            {
                ["type"] = type,
                ["name"] = c.gameObject.name,
                ["enabled"] = c.enabled,
                ["active"] = Active(c.gameObject, canShow),
                ["isActive"] = P("IsActive").boolValue,
                ["locked"] = P("Locked").boolValue,
                ["node"] = TransformPaths.OrOutside(node, avatar),
                ["weight"] = P("GlobalWeight").floatValue,
                ["sources"] = sources,
                ["solveInLocalSpace"] = P("SolveInLocalSpace").boolValue,
                ["freezeToWorld"] = P("FreezeToWorld").boolValue,
                ["smoothing"] = P("SmoothingFactor").floatValue,
            };
            if (node != c.transform) o["owner"] = TransformPaths.OrOutside(c.transform, avatar);
            List<object?> Axes3(string prefix) => new List<object?> { P(prefix + "X").boolValue, P(prefix + "Y").boolValue, P(prefix + "Z").boolValue };
            switch (type)
            {
                case "position":
                    o["translationAtRest"] = Vec(P("PositionAtRest").vector3Value);
                    o["translationOffset"] = Vec(P("PositionOffset").vector3Value);
                    o["translationAxis"] = Axes3("AffectsPosition");
                    break;
                case "rotation":
                    o["rotationAtRest"] = Vec(P("RotationAtRest").vector3Value);
                    o["rotationOffset"] = Vec(P("RotationOffset").vector3Value);
                    o["rotationAxis"] = Axes3("AffectsRotation");
                    break;
                case "scale":
                    o["scaleAtRest"] = Vec(P("ScaleAtRest").vector3Value);
                    o["scaleOffset"] = Vec(P("ScaleOffset").vector3Value);
                    o["scalingAxis"] = Axes3("AffectsScale");
                    break;
                case "parent":
                    o["translationAtRest"] = Vec(P("PositionAtRest").vector3Value);
                    o["rotationAtRest"] = Vec(P("RotationAtRest").vector3Value);
                    o["translationOffsets"] = positions;
                    o["rotationOffsets"] = rotations;
                    o["translationAxis"] = Axes3("AffectsPosition");
                    o["rotationAxis"] = Axes3("AffectsRotation");
                    break;
                case "aim":
                    o["rotationAtRest"] = Vec(P("RotationAtRest").vector3Value);
                    o["rotationOffset"] = Vec(P("RotationOffset").vector3Value);
                    o["rotationAxis"] = Axes3("AffectsRotation");
                    o["aimVector"] = Vec(P("AimAxis").vector3Value);
                    o["upVector"] = Vec(P("UpAxis").vector3Value);
                    // 名前は Unity の Aim Constraint の WorldUpType と同じ（SceneUp・ObjectUp・ObjectRotationUp・Vector・None）
                    var worldUp = P("WorldUp");
                    o["worldUpType"] = worldUp.enumValueIndex >= 0 && worldUp.enumValueIndex < worldUp.enumNames.Length ? worldUp.enumNames[worldUp.enumValueIndex] : worldUp.intValue.ToString();
                    o["worldUpVector"] = Vec(P("WorldUpVector").vector3Value);
                    if (P("WorldUpTransform").objectReferenceValue is Transform up) o["worldUpObject"] = TransformPaths.OrOutside(up, avatar);
                    break;
                case "lookAt":
                    o["rotationAtRest"] = Vec(P("RotationAtRest").vector3Value);
                    o["rotationOffset"] = Vec(P("RotationOffset").vector3Value);
                    o["roll"] = P("Roll").floatValue;
                    o["useUpObject"] = P("UseUpTransform").boolValue;
                    if (P("WorldUpTransform").objectReferenceValue is Transform lookUp) o["worldUpObject"] = TransformPaths.OrOutside(lookUp, avatar);
                    break;
            }
            return o;
        }

        private static SerializedProperty Prop(SerializedObject so, string name, string what) =>
            so.FindProperty(name) ?? throw new ExportException($"{what}に {name} の欄がありません（VRChat SDK の版が想定と違います）");

        /// <summary>enum・整数・真偽を整数で（古い SDK の真偽の欄は 0 か 1）</summary>
        private static int Int(SerializedProperty p) => p.propertyType == SerializedPropertyType.Boolean ? (p.boolValue ? 1 : 0) : p.intValue;

        private static List<object?> Vec(Vector3 v) => new List<object?> { v.x, v.y, v.z };

        private static List<object?> Axes(Axis axis) => new List<object?> { (axis & Axis.X) != 0, (axis & Axis.Y) != 0, (axis & Axis.Z) != 0 };

        /// <summary>キーがあれば (位置, 値, 入りの傾き, 出の傾き) を並べる。無限大の傾き（段差）は null</summary>
        private static void Curve(Tree o, SerializedProperty p, string key)
        {
            var curve = p.animationCurveValue;
            if (curve == null || curve.length == 0) return;
            var keys = new List<object?>();
            foreach (var k in curve.keys)
            {
                keys.Add(k.time);
                keys.Add(k.value);
                keys.Add(float.IsInfinity(k.inTangent) || float.IsNaN(k.inTangent) ? (object?)null : k.inTangent);
                keys.Add(float.IsInfinity(k.outTangent) || float.IsNaN(k.outTangent) ? (object?)null : k.outTangent);
            }
            o[key] = keys;
        }

        /// <summary>「Other」を選んだときの相手の絞り込み</summary>
        private static void Filter(Tree o, SerializedObject so, string name)
        {
            var p = so.FindProperty(name);
            if (p == null) return;
            var f = new Tree();
            var self = p.FindPropertyRelative("allowSelf");
            var others = p.FindPropertyRelative("allowOthers");
            if (self != null) f["allowSelf"] = self.boolValue;
            if (others != null) f["allowOthers"] = others.boolValue;
            o[name] = f;
        }
    }
}
