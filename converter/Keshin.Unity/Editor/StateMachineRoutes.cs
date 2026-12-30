using System;
using System.Collections.Generic;
using System.Linq;
using UnityEditor.Animations;

namespace Keshin.Unity
{
    /// <summary>
    /// レイヤーの状態機械を 1 列に開く道具（<see cref="GimmickBuilder"/> が使う）。サブステートマシンの中の状態も見つけた順に並べ、
    /// サブステートマシンへの遷移と出口を、条件付きの行き先（<see cref="Route"/>）の並びにする。動きは Unity で確かめたもの（tools/unity-probe）:
    /// <list type="bullet">
    /// <item>サブステートマシンへ入ると、その入口の遷移を順に確かめ、どれも合わなければその最初の状態</item>
    /// <item>サブステートマシンの出口からは、親の「サブステートマシンからの遷移」を順に確かめ、どれも合わなければ親の最初の状態（親の入口の遷移は見ない）</item>
    /// <item>いちばん上の出口（と、いちばん上の状態機械へ入る遷移）は行き先 -1。Mod が再生中にレイヤーの入口の遷移を確かめる</item>
    /// <item>サブステートマシンの Any State の遷移は、Unity でも使われない（<see cref="SubAnyStates"/> に数えるだけ）</item>
    /// </list>
    /// </summary>
    internal sealed class StateMachineRoutes
    {
        private const int MaxDepth = 16;

        private readonly Action<string> drop;
        private readonly HashSet<AnimatorState> seen = new HashSet<AnimatorState>();

        /// <param name="drop">写さなかったものを知らせる先（理由）</param>
        public StateMachineRoutes(AnimatorStateMachine root, Action<string> drop)
        {
            Root = root;
            this.drop = drop;
            Collect(root, null, "");
        }

        public AnimatorStateMachine Root { get; }
        public List<AnimatorState> States { get; } = new List<AnimatorState>();

        /// <summary>状態の名前（サブステートマシンの中なら「サブステートマシン/状態」）</summary>
        public List<string> Names { get; } = new List<string>();

        /// <summary>状態を持つ状態機械</summary>
        public List<AnimatorStateMachine> Owners { get; } = new List<AnimatorStateMachine>();

        public Dictionary<AnimatorStateMachine, AnimatorStateMachine> Parents { get; } = new Dictionary<AnimatorStateMachine, AnimatorStateMachine>();

        /// <summary>サブステートマシンの Any State の遷移の数（Unity でも使われない）</summary>
        public int SubAnyStates { get; private set; }

        private void Collect(AnimatorStateMachine sm, AnimatorStateMachine? parent, string prefix)
        {
            if (parent != null)
            {
                if (Parents.ContainsKey(sm)) return;
                Parents[sm] = parent;
                SubAnyStates += sm.anyStateTransitions.Count(t => t != null);
            }
            foreach (var cs in sm.states)
            {
                if (cs.state == null || !seen.Add(cs.state)) continue;
                States.Add(cs.state);
                Names.Add(prefix + cs.state.name);
                Owners.Add(sm);
            }
            foreach (var child in sm.stateMachines) if (child.stateMachine != null) Collect(child.stateMachine, sm, prefix + child.stateMachine.name + "/");
        }

        /// <summary>条件付きの行き先（状態の番号。-1 はいちばん上の出口）</summary>
        public sealed class Route
        {
            public Route(IEnumerable<AnimatorCondition> conditions, int destination)
            {
                Conditions = conditions.ToList();
                Destination = destination;
            }

            public List<AnimatorCondition> Conditions { get; }
            public int Destination { get; }

            public Route After(IEnumerable<AnimatorCondition> first) => new Route(first.Concat(Conditions), Destination);
        }

        /// <summary>ミュートしていない遷移。ソロがあればソロだけ（Unity と同じ）</summary>
        public static List<T> Active<T>(IEnumerable<T> list) where T : AnimatorTransitionBase
        {
            var active = list.Where(t => t != null && !t.mute).ToList();
            return active.Any(t => t.solo) ? active.Where(t => t.solo).ToList() : active;
        }

        /// <summary>最初の条件のない行き先まで（そのあとへは届かない）</summary>
        public static List<Route> UpToUnconditional(List<Route> routes)
        {
            var cut = routes.FindIndex(r => r.Conditions.Count == 0);
            return cut < 0 ? routes : routes.Take(cut + 1).ToList();
        }

        /// <summary>状態機械 sm へ入ったときの行き先: 入口の遷移を順に、最後に（<paramref name="withDefault"/> なら）その最初の状態</summary>
        public List<Route> Enter(AnimatorStateMachine sm, int depth = 0, bool withDefault = true)
        {
            var routes = new List<Route>();
            if (depth > MaxDepth)
            {
                drop("深すぎるサブステートマシンの入れ子");
                return routes;
            }
            foreach (var e in Active(sm.entryTransitions))
            {
                foreach (var r in Follow(e, sm, depth + 1)) routes.Add(r.After(e.conditions));
            }
            var d = States.IndexOf(sm.defaultState);
            if (withDefault && d >= 0) routes.Add(new Route(Array.Empty<AnimatorCondition>(), d));
            return routes;
        }

        /// <summary>状態機械 sm の出口から出たときの行き先</summary>
        public List<Route> Exit(AnimatorStateMachine sm, int depth = 0)
        {
            if (sm == Root || !Parents.TryGetValue(sm, out var parent)) return new List<Route> { new Route(Array.Empty<AnimatorCondition>(), -1) };
            var routes = new List<Route>();
            if (depth > MaxDepth)
            {
                drop("深すぎるサブステートマシンの入れ子");
                return routes;
            }
            foreach (var t in Active(parent.GetStateMachineTransitions(sm)))
            {
                foreach (var r in Follow(t, parent, depth + 1)) routes.Add(r.After(t.conditions));
            }
            var d = States.IndexOf(parent.defaultState);
            if (d >= 0) routes.Add(new Route(Array.Empty<AnimatorCondition>(), d));
            return routes;
        }

        /// <summary>状態機械 owner の中の遷移 t の行き先</summary>
        public List<Route> Follow(AnimatorTransitionBase t, AnimatorStateMachine owner, int depth = 0)
        {
            if (t.isExit) return Exit(owner, depth);
            if (t.destinationState != null)
            {
                var d = States.IndexOf(t.destinationState);
                return d >= 0 ? new List<Route> { new Route(Array.Empty<AnimatorCondition>(), d) } : new List<Route>();
            }
            var target = t.destinationStateMachine;
            if (target == null) return new List<Route>();
            // いちばん上の状態機械へ入るのは、いちばん上の出口と同じ（Mod がレイヤーの入口の遷移を確かめる）
            if (target == Root) return new List<Route> { new Route(Array.Empty<AnimatorCondition>(), -1) };
            return Parents.ContainsKey(target) ? Enter(target, depth) : new List<Route>();
        }
    }
}
