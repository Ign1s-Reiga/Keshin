using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using Keshin.Format;
using UnityEditor;
using UnityEngine;

namespace Keshin.Unity
{
    /// <summary>
    /// メニュー「ConvertVRCAtoKeshin / 書き出し」の画面（設計書「Unity アドオンの作り方」）。
    /// アバター・名前・作者・基準身長・変換シェーダー・利用規約の申告・状態ごとのモーション・書き出し先を選び、結果（大きさ・注意・上限超え）を見せる。
    /// 書き出す中身を先に作り、上限を超えていれば保存先を聞く前に書き出すかを聞く。結果はダイアログとコンソールにも出す
    /// </summary>
    public sealed class KeshinExportWindow : EditorWindow
    {
        private const string Title = "ConvertVRCAtoKeshin";
        private const string DescriptorType = "VRC.SDK3.Avatars.Components.VRCAvatarDescriptor";

        private GameObject? avatar;
        private string avatarName = "";
        private string author = "";
        private bool licenseConfirmed;
        private bool autoHeight = true;
        private float height = 1.5f;
        private bool png;
        private bool allowOverLimits;
        private bool gimmick = true;
        private bool convertShaders = true;
        private List<string> convertible = new List<string>();
        private int textureMiB = (int)(KeshinLimits.Default.MaxTextureMemoryBytes / (1024 * 1024));
        private bool showMotions = true;
        private RuntimeAnimatorController? motionSource;
        private AnimationClip?[] motions = new AnimationClip?[MotionSlots.Count];
        private string[] motionFrom = new string[MotionSlots.Count];
        private List<string> baseNotes = new List<string>();
        private Vector2 scroll;
        private string? message;
        private MessageType messageType;
        private List<string> details = new List<string>();

        [MenuItem("ConvertVRCAtoKeshin/書き出し")]
        public static void Open()
        {
            var w = GetWindow<KeshinExportWindow>(Title);
            w.minSize = new Vector2(420, 480);
            if (w.avatar == null) w.SetAvatar(FromSelection());
        }

        /// <summary>選んでいる物体の親をたどって、アバターの記述子か Animator のある物体</summary>
        private static GameObject? FromSelection()
        {
            for (var t = Selection.activeTransform; t != null; t = t.parent)
            {
                foreach (var c in t.GetComponents<MonoBehaviour>())
                {
                    if (c != null && c.GetType().FullName == DescriptorType) return t.gameObject;
                }
            }
            var a = Selection.activeTransform != null ? Selection.activeTransform.GetComponentInParent<Animator>() : null;
            return a != null ? a.gameObject : null;
        }

        private void SetAvatar(GameObject? go)
        {
            avatar = go;
            message = null;
            details.Clear();
            if (go == null) return;
            avatarName = go.name;
            // 組み立て処理（NDMF）の前のマテリアルで数える。書き出しでは組み立てたあとのマテリアルを変換する
            convertible = go.GetComponentsInChildren<Renderer>(true).SelectMany(r => r.sharedMaterials).Where(m => m != null && ShaderConverter.CanConvert(m.shader))
                .Select(m => m.shader.name).Distinct().OrderBy(n => n, StringComparer.Ordinal).ToList();
            FillMotions();
        }

        private void FillMotions()
        {
            motions = new AnimationClip?[MotionSlots.Count];
            motionFrom = new string[MotionSlots.Count];
            baseNotes = new List<string>();
            if (avatar == null) return;
            var found = motionSource != null ? BaseLayerMotions.FromController(motionSource) : BaseLayerMotions.Find(avatar);
            for (var i = 0; i < MotionSlots.Count; i++)
            {
                motions[i] = found.Clips[i];
                motionFrom[i] = found.From[i] ?? "";
            }
            baseNotes = found.Notes;
        }

        private void OnGUI()
        {
            scroll = EditorGUILayout.BeginScrollView(scroll);
            EditorGUI.BeginChangeCheck();
            var picked = (GameObject?)EditorGUILayout.ObjectField("アバター", avatar, typeof(GameObject), true);
            if (EditorGUI.EndChangeCheck()) SetAvatar(picked);
            if (avatar == null)
            {
                EditorGUILayout.HelpBox("書き出すアバター（シーンに置いたもの）を選んでください", MessageType.Info);
                EditorGUILayout.EndScrollView();
                return;
            }

            avatarName = EditorGUILayout.TextField("名前", avatarName);
            author = EditorGUILayout.TextField("作者", author);
            autoHeight = EditorGUILayout.Toggle("身長をメッシュから求める", autoHeight);
            using (new EditorGUI.DisabledScope(autoHeight)) height = EditorGUILayout.FloatField("基準身長（m）", height);
            png = EditorGUILayout.Toggle("テクスチャを PNG で書く", png);
            textureMiB = Mathf.Clamp(EditorGUILayout.IntField("テクスチャのメモリの予算（MiB）", textureMiB), 16, 4096);
            EditorGUILayout.LabelField(" ", "テクスチャを広げたときの合計。超えると大きい画像から縮めます（変換シェーダーだけが使うものは別に数えます）", EditorStyles.miniLabel);
            gimmick = EditorGUILayout.Toggle("ギミックを入れる", gimmick);
            EditorGUILayout.LabelField(" ", "FX レイヤー・表情メニューと、FX で出せる隠れた衣装", EditorStyles.miniLabel);
            convertShaders = EditorGUILayout.Toggle("シェーダーを変換して入れる", convertShaders);
            EditorGUILayout.LabelField(" ", "lilToon 本体のマテリアルを、ゲームでも同じ計算で描けるようにします（変換できないものは Mod 独自で描きます）", EditorStyles.miniLabel);
            if (convertShaders)
            {
                EditorGUILayout.HelpBox(convertible.Count > 0
                        ? $"変換するシェーダー: {string.Join("、", convertible)}\nlilToon は MIT ライセンスです。著作権と許諾の表示（LICENSE の全文）を .keshin に入れます"
                        : "変換できるシェーダーのマテリアルがありません",
                    MessageType.None);
            }
            allowOverLimits = EditorGUILayout.Toggle("上限を超えても聞かずに書き出す", allowOverLimits);
            if (allowOverLimits) EditorGUILayout.HelpBox("上限を超えたアバターは、受け取る側のサーバーが上限を上げていないと読めません", MessageType.None);

            EditorGUILayout.Space();
            var shaders = convertShaders && convertible.Count > 0;
            licenseConfirmed = EditorGUILayout.ToggleLeft(shaders ? "元アバターと変換するシェーダーの利用規約で、このような使い方が認められていることを確認しました" : "元アバターの利用規約で、このような使い方が認められていることを確認しました", licenseConfirmed);

            EditorGUILayout.Space();
            showMotions = EditorGUILayout.Foldout(showMotions, "アバター自身のモーション", true);
            if (showMotions) Motions();

            EditorGUILayout.Space();
            // ダイアログは画面を描き終えてから出す（描いている途中に出すとレイアウトが崩れる）
            if (GUILayout.Button("書き出す…", GUILayout.Height(32))) EditorApplication.delayCall += Export;
            if (message != null) EditorGUILayout.HelpBox(message, messageType);
            foreach (var d in details) EditorGUILayout.HelpBox(d, MessageType.Warning);
            EditorGUILayout.EndScrollView();
        }

        private void Motions()
        {
            EditorGUILayout.HelpBox(
                "空の枠は Mod に同梱したモーションを使います。ここで選んだモーションはアバターの .keshin に入り、一緒に遊ぶ人にも届きます。" +
                "モーションの利用規約でそうしてよいか確かめてください。VRChat SDK のモーション（proxy_）は使えません",
                MessageType.Info);
            motionSource = (RuntimeAnimatorController?)EditorGUILayout.ObjectField("選ぶ元のアニメーター", motionSource, typeof(RuntimeAnimatorController), false);
            EditorGUILayout.LabelField(" ", "空ならアバターの Base レイヤーから選びます", EditorStyles.miniLabel);
            if (GUILayout.Button("モーションを選び直す")) FillMotions();
            foreach (var note in baseNotes) EditorGUILayout.LabelField(note, EditorStyles.miniLabel);
            for (var i = 0; i < MotionSlots.Count; i++)
            {
                EditorGUI.BeginChangeCheck();
                motions[i] = (AnimationClip?)EditorGUILayout.ObjectField(MotionSlots.Labels[i], motions[i], typeof(AnimationClip), false);
                if (EditorGUI.EndChangeCheck()) motionFrom[i] = "";
                if (motions[i] != null && !MotionSlots.Usable(motions[i], out var why)) EditorGUILayout.HelpBox(why, MessageType.Error);
                else if (!string.IsNullOrEmpty(motionFrom[i])) EditorGUILayout.LabelField(" ", motionFrom[i], EditorStyles.miniLabel);
            }
        }

        private void Export()
        {
            if (avatar == null) return;
            var settings = new ExportSettings
            {
                Name = avatarName,
                Author = author,
                LicenseConfirmed = licenseConfirmed,
                Height = autoHeight ? (float?)null : height,
                Png = png,
                TextureMemoryMiB = textureMiB,
                Gimmick = gimmick,
                ConvertShaders = convertShaders,
                // 上限超えは止めずに集め、保存先を聞く前に知らせる
                AllowOverLimits = true,
                Motions = (AnimationClip?[])motions.Clone(),
            };
            details.Clear();
            message = null;
            ExportResult result;
            try
            {
                EditorUtility.DisplayProgressBar(Title, "書き出す中身を作っています…", 0.5f);
                result = KeshinExporter.Export(avatar, settings);
            }
            catch (Exception e) when (e is ExportException || e is KeshinWriteException)
            {
                Fail(e.Message);
                return;
            }
            finally
            {
                EditorUtility.ClearProgressBar();
            }
            foreach (var o in result.OverLimits) details.Add("上限超え: " + o);
            details.AddRange(result.Warnings);

            if (result.OverLimits.Count > 0 && !allowOverLimits)
            {
                var over = string.Join("\n", result.OverLimits.Select(o => "・" + o));
                var ask = $"上限を超えています。受け取る側のサーバーが上限を上げていないと、このアバターは読めません。\n\n{over}\n\nこのまま書き出しますか？";
                if (!EditorUtility.DisplayDialog(Title, ask, "書き出す", "やめる"))
                {
                    Report("書き出しをやめました（上限を超えています）", MessageType.Warning);
                    return;
                }
            }

            var path = EditorUtility.SaveFilePanel("Keshin の書き出し先", "", (avatarName.Length > 0 ? avatarName : avatar.name) + ".keshin", "keshin");
            if (string.IsNullOrEmpty(path))
            {
                Report("書き出しをやめました", MessageType.Info);
                return;
            }
            try
            {
                File.WriteAllBytes(path, result.File);
            }
            catch (Exception e) when (e is IOException || e is UnauthorizedAccessException)
            {
                Fail($"{path} に書けませんでした: {e.Message}");
                return;
            }

            var a = result.Avatar;
            Report($"書き出しました: {path}\n{result.File.Length / (1024f * 1024f):0.0} MB、ポリゴン {result.Triangles:N0}、頂点 {result.Vertices:N0}、" +
                 $"マテリアル {a.Materials.Count}（変換シェーダー {a.Shaders.Materials.Count}）、テクスチャ {a.Images.Count}、揺れもの {a.Springs.Springs.Count}、" +
                 $"コンストレイント {a.Constraints.Constraints.Count}、モーション {a.Motions.Motions.Count}、基準身長 {a.Meta.BaseHeight:0.00} m", MessageType.Info);
            foreach (var d in details) Debug.LogWarning($"{Title}: {d}");
            var done = $"書き出しました。\n\n{path}\n{result.File.Length / (1024f * 1024f):0.0} MB" + (result.OverLimits.Count > 0 ? $"（上限超え {result.OverLimits.Count} 件）" : "");
            if (EditorUtility.DisplayDialog(Title, done, "フォルダを開く", "閉じる")) EditorUtility.RevealInFinder(path);
        }

        /// <summary>画面の下とコンソールに結果を出す</summary>
        private void Report(string text, MessageType type)
        {
            message = text;
            messageType = type;
            if (type == MessageType.Warning) Debug.LogWarning($"{Title}: {text}");
            else Debug.Log($"{Title}: {text}");
            Repaint();
        }

        /// <summary>書き出せなかったことを、画面の下・コンソール・ダイアログに出す</summary>
        private void Fail(string why)
        {
            message = "書き出せませんでした: " + why;
            messageType = MessageType.Error;
            Debug.LogError($"{Title}: {message}");
            Repaint();
            EditorUtility.DisplayDialog(Title, message, "閉じる");
        }
    }
}
