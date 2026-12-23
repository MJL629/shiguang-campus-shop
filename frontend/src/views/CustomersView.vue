<!-- AI-assisted with Codex. Contact details and service notes are only available to staff. -->
<script setup>
import { ref, computed, onMounted } from "vue";
import { request } from "../lib/api";
import { money, statuses, time } from "../lib/shop";

const tags = { NORMAL: "普通客户", FOLLOW_UP: "待跟进", REGULAR: "常客" };
const input = ref(""), query = ref(""), page = ref(1), total = ref(0);
const customers = ref([]), loading = ref(false), error = ref("");
const pages = computed(() => Math.max(1, Math.ceil(total.value / 10)));
const dialog = ref(null), selected = ref(null), tag = ref(""), note = ref("");
const saving = ref(false), saved = ref(false), saveError = ref("");
const mode = ref("views"), events = ref([]), eventPage = ref(1), eventCount = ref(0);
const reading = ref(false), readError = ref("");
const eventPages = computed(() => Math.max(1, Math.ceil(eventCount.value / 6)));
let listSequence = 0, logSequence = 0;

async function load(next = 1) {
  const seq = ++listSequence;
  loading.value = true;
  error.value = "";
  try {
    const params = new URLSearchParams({ keyword: query.value, page: next });
    const data = await request("/admin/customers?" + params);
    if (seq !== listSequence) return;
    customers.value = data.items;
    total.value = data.total;
    page.value = data.page;
  } catch (e) {
    if (seq === listSequence) error.value = e.message;
  } finally {
    if (seq === listSequence) loading.value = false;
  }
}
function search() {
  query.value = input.value.trim();
  load();
}
function openProfile(customer) {
  selected.value = customer;
  tag.value = customer.serviceTag;
  note.value = customer.serviceNote;
  saved.value = false;
  saveError.value = "";
  dialog.value.showModal();
  read("views");
}
async function read(kind, next = 1) {
  const seq = ++logSequence;
  mode.value = kind;
  reading.value = true;
  readError.value = "";
  eventPage.value = next;
  try {
    const data = await request(`/admin/customers/${selected.value.id}/${kind}?page=${next}`);
    if (seq !== logSequence) return;
    events.value = data.items;
    eventCount.value = data.total;
  } catch (e) {
    if (seq === logSequence) readError.value = e.message;
  } finally {
    if (seq === logSequence) reading.value = false;
  }
}
async function save() {
  if (saving.value) return;
  saving.value = true;
  saved.value = false;
  saveError.value = "";
  const body = { serviceTag: tag.value, serviceNote: note.value.trim() };
  try {
    await request("/admin/customers/" + selected.value.id, { method: "PUT", body });
    Object.assign(selected.value, body);
    saved.value = true;
  } catch (e) {
    saveError.value = e.message;
  } finally {
    saving.value = false;
  }
}
defineExpose({ refresh: () => load(page.value) });
onMounted(() => load());
</script>

<template>
  <section aria-label="客户管理">
    <div class="admin-toolbar">
      <form class="search" @submit.prevent="search">
        <input v-model="input" type="search" maxlength="100" aria-label="搜索客户" placeholder="搜索昵称、用户名或邮箱" />
        <button>搜索 ↗</button>
      </form>
      <button v-if="query" class="text-button" @click="input = ''; search()">清除筛选</button>
      <span class="muted">共 {{ total }} 位客户</span>
    </div>
    <p v-if="loading" class="state">正在读取客户档案…</p>
    <p v-else-if="error" role="alert" class="state">{{ error }} <button @click="load(page)">重试</button></p>
    <div v-else-if="customers.length" class="table-wrap">
      <table>
        <thead><tr><th>客户 / 用户名</th><th>联系邮箱</th><th>浏览次数</th><th>最近浏览</th>
          <th>已付款订单</th><th>累计消费</th><th>客户标签</th><th>操作</th></tr></thead>
        <tbody>
          <tr v-for="c in customers" :key="c.id">
            <td><strong>{{ c.displayName }}</strong><small class="block muted">@{{ c.username }}</small></td>
            <td>{{ c.email }}</td><td><span class="compact">浏览 </span>{{ c.viewCount }} 次</td>
            <td><span class="compact">最近浏览 </span>{{ c.lastViewedAt ? time(c.lastViewedAt) : "暂无" }}</td>
            <td><span class="compact">已付 </span>{{ c.orderCount }} 单</td><td><span class="compact">消费 </span>¥{{ money(c.paidTotal) }}</td>
            <td><span class="tag" :class="c.serviceTag">{{ tags[c.serviceTag] }}</span></td>
            <td><button class="text-button" @click="openProfile(c)">查看档案 ↗</button></td>
          </tr>
        </tbody>
      </table>
    </div>
    <p v-else class="mini-empty">{{ query ? "没有匹配的客户，换个关键词试试。" : "暂无顾客注册。" }}</p>
    <div v-if="!loading && !error && pages > 1" class="pager">
      <button :disabled="page === 1" @click="load(page-1)">上一页</button>
      {{ page }} / {{ pages }}
      <button :disabled="page >= pages" @click="load(page+1)">下一页</button>
    </div>
    <p class="dashboard-note">浏览次数按顾客登录后打开商品详情的次数统计。消费仅计已付款订单，不含预置演示数据。</p>
  </section>

  <dialog ref="dialog" class="profile" aria-labelledby="profile-title" @cancel="saving && $event.preventDefault()">
    <template v-if="selected">
      <div class="profile-heading">
        <div>
          <span class="kicker">客户档案 · @{{ selected.username }}</span>
          <h2 id="profile-title">{{ selected.displayName }}</h2>
          <div class="muted">{{ selected.email }}　·　注册于 {{ time(selected.createdAt) }}</div>
        </div>
        <button class="close" aria-label="关闭客户档案" :disabled="saving" @click="dialog.close()">×</button>
      </div>
      <div class="totals">
        <span>商品浏览 <b>{{ selected.viewCount }}</b> 次</span>
        <span>已付款 <b>{{ selected.orderCount }}</b> 单</span>
        <span>累计消费 <b>¥{{ money(selected.paidTotal) }}</b></span>
      </div>
      <form class="profile-edit" @submit.prevent="save" @input="saved=false">
        <label>客户标签
          <select v-model="tag" :disabled="saving">
            <option v-for="(name,key) in tags" :key="key" :value="key">{{ name }}</option>
          </select>
        </label>
        <label>服务备注 · 仅销售端可见
          <input v-model="note" :disabled="saving" maxlength="300" placeholder="记录补货需求等，勿填敏感资料" />
        </label>
        <button class="primary" :disabled="saving">{{ saving ? "保存中…" : saved ? "已保存 ✓" : "保存档案" }}</button>
      </form>
      <p v-if="saveError" class="form-error" role="alert">{{ saveError }}</p>
      <div class="admin-tabs">
        <button v-for="(label,key) in {views:'浏览记录', purchases:'购买记录'}" :key="key"
          :class="{active:mode===key}" :aria-pressed="mode===key" @click="read(key)">{{ label }}</button>
      </div>
      <p v-if="reading" class="mini-empty">正在读取记录…</p>
      <p v-else-if="readError" role="alert">{{ readError }} <button @click="read(mode,eventPage)">重试</button></p>
      <template v-else>
        <p v-if="!events.length" class="mini-empty">{{ mode === 'views' ? '还没有浏览记录。' : '还没有已付款的商品。' }}</p>
        <ul v-else class="activity">
          <li v-for="(event,index) in events" :key="index">
            <div>
              <strong>{{ event.productName }}</strong>
              <small v-if="event.orderNumber">{{ event.orderNumber }} · {{ statuses[event.status] }}</small>
            </div>
            <span v-if="event.orderNumber">¥{{ money(event.unitPrice) }} × {{ event.quantity }}</span>
            <time>{{ time(event.viewedAt || event.paidAt) }}</time>
          </li>
        </ul>
        <div v-if="eventPages > 1" class="pager">
          <button :disabled="eventPage === 1" @click="read(mode, eventPage-1)">上一页</button>
          {{ eventPage }} / {{ eventPages }}
          <button :disabled="eventPage >= eventPages" @click="read(mode,eventPage+1)">下一页</button>
        </div>
      </template>
    </template>
  </dialog>
</template>

<style scoped>
td { white-space: nowrap; }
td:first-child, td:nth-child(2) { white-space: normal; overflow-wrap: anywhere; min-width: 120px; max-width: 210px; }
.tag { border-radius: 20px; padding: 5px 10px; background: #e9eee1; color: #385b42; }
.tag.FOLLOW_UP { color: #90532f; background: #fae9d8; }
.tag.REGULAR { color: #f6f4e8; background: #42654c; }
.profile { width: min(760px, 94vw); max-height: 90dvh; padding: 32px; overflow-y: auto; font-size: 13px; }
.profile-heading, .pager, .totals, .activity li { display: flex; align-items: center; gap: 16px; }
.profile-heading { justify-content: space-between; overflow-wrap: anywhere; }
.profile-heading h2 { font-size: 26px; margin: 8px 0; }
.profile .close { position: static; flex: none; }
.totals { flex-wrap: wrap; justify-content: space-between; margin: 22px 0; padding: 16px 20px; background: #eef0e4; }
.totals b { font: 22px Georgia, serif; margin-left: 6px; }
.profile-edit { display: grid; grid-template-columns: 125px 1fr auto; gap: 12px; align-items: end; }
.profile-edit label { min-width: 0; font-size: 12px; }
.profile-edit input, .profile-edit select { width: 100%; border: 1px solid var(--line); background: #fffef9; padding: 0 10px; color: inherit; margin-top: 8px; }
.profile-edit input, .profile-edit select, .profile-edit button { height: 42px; min-height: 42px; }
.profile .admin-tabs { margin: 18px 0 0; justify-content: start; gap: 24px; }
.activity { list-style: none; margin: 0; padding: 0; }
.activity li { border-bottom: 1px solid var(--line); padding: 15px 0; flex-wrap: wrap; }
.activity li div { flex: 1; min-width: 160px; overflow-wrap: anywhere; }
.activity small { display: block; margin-top: 5px; }
.activity time, .activity small { color: #69715c; font-size: 12px; }
.pager { justify-content: center; margin-top: 18px; }
.pager button { background: transparent; color: inherit; border: 1px solid var(--line); padding: 6px 12px; }
.compact { display: none; }
@media(max-width: 900px) {
  .table-wrap { border: none; }
  table, tbody { display: block; background: transparent; }
  thead { position: absolute; height: 1px; width: 1px; overflow: hidden; clip-path: inset(50%); }
  tr { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 10px 5px; align-items: center;
    background: #fdfbf6; border: 1px solid var(--line); padding: 16px; margin-bottom: 12px; }
  td, td:first-child, td:nth-child(2) { padding: 0; min-width: 0; max-width: none;
    white-space: normal; border: none; overflow-wrap: anywhere; }
  td:first-child { grid-column: 1/3; }
  td:nth-child(7) { grid-column: 3; grid-row: 1; text-align: right; }
  td:nth-child(2), td:nth-child(4) { grid-column: 1/-1; color: #6b7760; }
  td:nth-child(4) { grid-row: 3; }
  td:last-child { grid-column: 1/-1; padding-top: 10px; border-top: 1px solid var(--line); }
  td:last-child button { width: 100%; min-height: 32px; }
  .compact { display: inline; color: #68785f; }
}
@media(max-width: 600px) {
  .profile { padding: 18px; }
  .profile-edit { grid-template-columns: 1fr; }
  .totals { gap: 9px; padding: 12px; }
  .activity li { gap: 6px; }
  .activity li time { flex-basis: 100%; }
}
</style>
