<!-- AI-assisted with Codex. Amount and reference are always issued by the server. -->
<script setup>
import { ref } from "vue";
import { request } from "../lib/api";
import { money, notify } from "../lib/shop";

const emit = defineEmits(["finished"]);
const dialog = ref(null), order = ref(null), busy = ref(false), error = ref("");
function show(value) {
  order.value = value;
  error.value = "";
  dialog.value.showModal();
}
defineExpose({ show });

async function pay() {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  try {
    await request("/orders/" + order.value.id + "/pay", { method: "POST" });
    dialog.value.close();
    notify("模拟付款成功，凭证可在订单中查看。未产生实际扣款。");
  } catch (e) {
    error.value = e.message + " 可返回订单页核对付款状态。";
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <dialog ref="dialog" class="confirm-dialog" aria-labelledby="pay-title"
    @cancel="busy && $event.preventDefault()" @close="emit('finished')">
    <span class="kicker">拾光小铺 · 课程演示</span>
    <h2 id="pay-title">确认模拟付款</h2>
    <p>订单号　{{ order?.orderNumber }}</p>
    <div class="receipt-lines">
      <p v-for="item in order?.items" :key="item.productId">
        <span>{{ item.productName }} × {{ item.quantity }}</span>
        <span>¥{{ money(item.unitPrice * item.quantity) }}</span>
      </p>
    </div>
    <p>应付金额　<strong>¥{{ money(order?.totalAmount) }}</strong></p>
    <p class="muted">本次模拟付款不会扣款，无需提供支付账号。稍后付款可在订单页继续，待付款订单保留 30 分钟。</p>
    <p v-if="error" role="alert" class="form-error">{{ error }}</p>
    <div class="button-row">
      <button class="secondary" :disabled="busy" @click="dialog.close()">稍后付款</button>
      <button class="primary" :disabled="busy" @click="pay">
        {{ busy ? "正在处理…" : "确认模拟付款" }}
      </button>
    </div>
  </dialog>
</template>

<style scoped>
.receipt-lines { border-block: 1px solid var(--line); max-height: 25vh; overflow: auto; }
.receipt-lines p { display: flex; justify-content: space-between; gap: 12px; font-size: 13px; }
.receipt-lines span:first-child { overflow-wrap: anywhere; }
.receipt-lines span:last-child { white-space: nowrap; }
.confirm-dialog .button-row button { margin: 0; }
strong { font: 26px Georgia, serif; color: #31573b; }
.button-row { flex-wrap: wrap; }
</style>
