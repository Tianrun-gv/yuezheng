import { createRouter, createWebHashHistory } from "vue-router";
import { loadSession, session } from "./api";
import type { Role } from "./types";

export const homeOf: Record<Role, string> = { ADMIN: "/admin", TEACHER: "/teacher", STUDENT: "/student" };

export const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: "/login", component: () => import("./views/Login.vue") },
    { path: "/teacher", component: () => import("./views/TeacherHome.vue"), meta: { role: "TEACHER" } },
    { path: "/teacher/assignments/:id", component: () => import("./views/Assignment.vue"), meta: { role: "TEACHER" } },
    { path: "/teacher/assignments/:id/guide/:student", component: () => import("./views/GuideLog.vue"), meta: { role: "TEACHER" } },
    { path: "/teacher/materials", component: () => import("./views/Materials.vue"), meta: { role: "TEACHER" } },
    { path: "/teacher/review/:id", component: () => import("./views/Review.vue"), meta: { role: "TEACHER" } },
    { path: "/teacher/topics", component: () => import("./views/Topics.vue"), meta: { role: "TEACHER" } },
    { path: "/teacher/topics/:id", component: () => import("./views/TopicEdit.vue"), meta: { role: "TEACHER" } },
    { path: "/teacher/logs", component: () => import("./views/Logs.vue"), meta: { role: "TEACHER" } },
    { path: "/teacher/clazz", component: () => import("./views/ClazzStats.vue"), meta: { role: "TEACHER" } },
    { path: "/student", component: () => import("./views/StudentHome.vue"), meta: { role: "STUDENT" } },
    { path: "/student/growth", component: () => import("./views/Growth.vue"), meta: { role: "STUDENT" } },
    { path: "/student/showcase", component: () => import("./views/Showcase.vue"), meta: { role: "STUDENT" } },
    { path: "/student/:id", component: () => import("./views/StudentWork.vue"), meta: { role: "STUDENT" } },
    { path: "/admin", component: () => import("./views/Admin.vue"), meta: { role: "ADMIN" } },
    { path: "/admin/logs", component: () => import("./views/Logs.vue"), meta: { role: "ADMIN" } },
    { path: "/:rest(.*)*", redirect: "/login" },
  ],
});

router.beforeEach(async to => {
  if (!session.loaded) {
    try {
      await loadSession();
    } catch {
      return to.path === "/login" ? true : "/login";
    }
  }
  const home = session.me && homeOf[session.me.role];
  if (to.path === "/login") return home || true;
  if (!home) return "/login";
  return to.meta.role === session.me!.role ? true : home;
});
