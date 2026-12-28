export type Role = "ADMIN" | "TEACHER" | "STUDENT";
export interface Me { id: number; username: string; name: string; role: Role }
export interface Question { id: number; n: number; about: string; text: string; asked_at: string; reply: string | null; replied_at: string | null }
export interface Share { status: "ASKED" | "SHARED" | "DECLINED"; note: string }
export interface ShowcaseRow { id: number; topic: string; open: boolean; mine: boolean; assignment_id?: number; title?: string; text?: string; note?: string }
export interface Quote { text: string; start: number; end: number }
export interface Typo { wrong: string; right: string; start: number; end: number }
export interface Topic {
  id: number; name: string; genre: string; min_chars: number; material: string; requirements: string;
  source?: string; exemplars?: Exemplar[]; own?: boolean; card?: Card;
}
export interface TopicRow extends Omit<Topic, "exemplars" | "card"> { exemplars: number; card: boolean }
export interface Exemplar { title: string; text: string; grade: string; note: string; source: string }
export interface CardText { core: string; on_topic: string[]; off_topic: string[]; limits: string[] }
export interface Card { card: CardText; by: string; time: string; stale: boolean }
export interface Assignment {
  id: number; topic_id: number; topic: string; clazz_id: number; clazz: string; due_at: string | null;
  timed: boolean; allow_guide: boolean; created_at: string; counts: Record<string, number>; asking: number; rows: Row[];
}
export type Clue =
  | { kind: "text"; title: string; author: string; book: string; about: string }
  | { kind: "news"; title: string; source: string; url: string; date: string }
  | { kind: "past"; title: string; topic: string; text: string };
export interface GuideMessage { n: number; who: "student" | "guide"; kind: string | null; text: string; ref: Clue | null; time?: string; steps?: { name: string; detail: string }[] | null }
export interface Guide { messages: GuideMessage[]; cards: { id: number; text: string }[]; left: number; suggest?: string }
export interface GuideLog { messages: GuideMessage[]; cards: { id: number; text: string }[]; student: string; topic: string; clazz_book: string }
export interface TextRow { id: number; title: string; author: string; book: string; themes: string[]; about: string; enabled: boolean; checked_by: string | null }
export interface NewsRow { id: number; title: string; source: string; url: string; date: string; themes: string[]; status: string }
export interface Materials { books: string[]; themes: string[]; clazzes: { id: number; name: string; book: string; set: boolean }[]; texts: TextRow[]; news: NewsRow[] }
export interface Row { asking: boolean; shared: boolean; rounds: number; care: boolean; student_id: number; student: string; version_id: number | null; n: number; title: string; state: string; final: number | null }
export interface Home { clazzes: { id: number; name: string; students: { id: number; name: string }[] }[]; assignments: Assignment[] }
export interface Advice { problem: string; suggestion: string; quote: string }
/** 改稿核对的一条。改前或改后是空的，表示新加或删掉。 */
export interface Change { before: Quote; after: Quote }
export interface Followup { problem: string; quote: string; state: string; changes: Change[] }
export interface Recheck { n: number; items: (Omit<Followup, "state"> & { suggestion: string; state: string | null })[]; teacher: Record<string, string> }
export interface Stem { total: number; dims: Record<string, { score: number; reason: string; quote: string }> }
export interface Deductions {
  chars: number; min_chars: number; short_by: number; short_points: number; title_missing: boolean; title_points: number;
  typo_count: number; typo_points: number; punct_points: number;
}
export interface Outcome {
  ready: boolean; waiting?: string[]; base: number; deduct: number; final: number; notes: string[];
  scores: Record<string, number>; grades: Record<string, string>; deductions: Deductions;
}
export interface AiItem { score: number; grade: string; reason: string; quotes: Quote[] }
export interface Version {
  id: number; n: number; versions: { id: number; n: number }[]; student: string; student_id: number; rounds: number; assignment_id: number; topic: Topic; title: string; text: string;
  status: "queued" | "running" | "waiting" | "error" | "done"; message: string | null; steps: { name: string; detail: string; seconds: number }[];
  draft?: { status: "ready" | "attention" | "manual"; flags: { code: string; text: string }[]; items: Record<string, AiItem>; typos: Typo[]; rules: Deductions; stem: Stem | null; advice: Advice[]; model?: string };
  evidence?: { on: Quote[]; off: Quote[] } | null;
  recorded_at?: string | null;
  review?: {
    items: Record<string, { score: number; comment: string | null; reason: string | null; note: string }>;
    accepted: boolean; punct: number; show_stem: boolean; note: string; off_typos: string[]; more_typos: Typo[]; off_advice: number[];
  };
  outcome?: Outcome; published_at?: string; changed?: boolean; questions: Question[]; share: Share | null; photos: number[]; recheck: Recheck | null;
}
/** 识别时拿不准的一处。other 是另一种读法，空的表示那里也许没有字。 */
export interface Doubt { start: number; end: number; other: string }
export interface Photo { id: number; found: { title: string; text: string; doubts: Doubt[] } }
export interface Meta { mode: "live" | "replay"; model: string; dims: string[]; bands: Record<string, number[]>; rubric: Record<string, Record<string, string>>; deductions: string[]; reasons: string[]; rejects: string[] }
export interface Result {
  items: Record<string, { score: number; grade: string; reason: string; quotes: Quote[] }>;
  total: { base: number; deduct: number; final: number; notes: string[] }; deductions: Deductions; typos: Typo[];
  stem: Stem | null; advice: Advice[]; note: string; followup?: Followup[];
}
export interface StudentVersion { n: number; title: string; text: string; submitted_at: string; published_at: string | null; result: Result | null; share: Share | null; photos: number[] }
export interface StudentWork {
  id: number; due_at: string | null; timed: boolean; closed: boolean; guide: boolean; topic: Topic; versions: StudentVersion[]; questions: Question[];
  writing: { title: string; text: string; saved_at: string } | null;
}
export interface StudentRow { id: number; topic: string; due_at: string | null; timed: boolean; closed: boolean; state: string; final: number | null; n: number | null; asked: "waiting" | "replied" | null; invited: boolean }
export interface Log { id: number; who: string; event: string; target: string; detail: string; createdAt: string }
export interface Brief { scores: Record<string, number>; final: number; deductions: Deductions; typos: Typo[]; advice: { problem: string; quote: string }[] }
export interface ClazzRow { id: number; topic: string; created_at: string; total: number; missing: string[]; handed: number; published: number }
export interface AssignmentStats { rows: (Brief & { version_id: number; student: string })[]; ai: { same: number; up: number; down: number; reasons: Record<string, number> } }
export interface GrowthVersion extends Brief { n: number; title: string; submitted_at: string; note: string; followup: Followup[] }
export interface GrowthRow { id: number; topic: string; versions: GrowthVersion[] }
