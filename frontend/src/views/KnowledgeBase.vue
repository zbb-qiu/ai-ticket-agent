<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h2 class="page-title">知识库</h2>
        <div class="page-subtitle">文档切分向量化后写入 Qdrant，供 AI 助手与工单处理建议做 RAG 检索；停用文档立即从向量库移除</div>
      </div>
      <a-space>
        <a-button :loading="loading" @click="load"><ReloadOutlined /> 刷新</a-button>
        <a-button v-if="canManage" type="primary" @click="uploadOpen = true"><UploadOutlined /> 上传文档</a-button>
      </a-space>
    </div>

    <a-row :gutter="16">
      <a-col :xs="24" :xl="15">
        <!-- 待审核草稿（v3.1）：工单/问题沉淀的知识需审核通过后才会进入向量库 -->
        <a-card v-if="canReview" :bordered="false" title="待审核草稿" style="margin-bottom: 16px">
          <template #extra>
            <a-tag :color="drafts.length ? 'orange' : 'default'">{{ drafts.length }} 篇待审核</a-tag>
          </template>
          <a-table :columns="draftColumns" :data-source="drafts" :loading="draftLoading" :pagination="{ pageSize: 5 }" row-key="id" size="small">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'docName'">
                <span>{{ record.docName }}</span>
                <a-tag v-if="record.reviewStatus === 2" color="red" style="margin-left: 6px">已驳回</a-tag>
              </template>
              <template v-else-if="column.key === 'source'">
                <a-tag :color="record.sourceType === 'PROBLEM' ? 'purple' : 'blue'">
                  {{ sourceLabel(record.sourceType) }}{{ record.sourceId ? ` #${record.sourceId}` : '' }}
                </a-tag>
              </template>
              <template v-else-if="column.key === 'action'">
                <a-space :size="4">
                  <a-popconfirm title="审核通过后将启用并写入向量库，确认发布？" @confirm="onApprove(record)">
                    <a-button type="link" size="small">通过</a-button>
                  </a-popconfirm>
                  <a-button type="link" size="small" danger @click="openReject(record)">驳回</a-button>
                </a-space>
              </template>
            </template>
            <template #emptyText>
              <a-empty description="暂无待审核草稿" :image-style="{ height: '36px' }" />
            </template>
          </a-table>
        </a-card>

        <!-- 知识缺口（v3.3）：AI 未命中/低置信度问题，据此补充文档形成知识闭环 -->
        <a-card v-if="canReview" :bordered="false" title="知识缺口" style="margin-bottom: 16px">
          <template #extra>
            <a-tag :color="gaps.length ? 'red' : 'default'">{{ gaps.length }} 条待补充</a-tag>
          </template>
          <a-table :columns="gapColumns" :data-source="gaps" :loading="gapLoading" :pagination="{ pageSize: 5 }" row-key="id" size="small">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'score'">{{ Number(record.score || 0).toFixed(2) }}</template>
              <template v-else-if="column.key === 'createTime'">{{ formatTime(record.createTime, 'MM-DD HH:mm') }}</template>
              <template v-else-if="column.key === 'action'">
                <a-button v-if="canManage" type="link" size="small" @click="onResolveGap(record)">标记已处理</a-button>
              </template>
            </template>
            <template #emptyText>
              <a-empty description="暂无知识缺口，AI 未命中的问题会记录在这里" :image-style="{ height: '36px' }" />
            </template>
          </a-table>
        </a-card>

        <a-card :bordered="false" title="文档列表">
          <template #extra>
            <a-space>
              <a-input
                v-model:value="docKeyword"
                placeholder="筛选文档名称/分类"
                allow-clear
                size="small"
                style="width: 180px"
              />
              <a-tag color="blue">共 {{ filteredDocs.length }} 篇</a-tag>
            </a-space>
          </template>
          <a-table :columns="columns" :data-source="filteredDocs" :loading="loading" :pagination="{ pageSize: 8 }" row-key="id" size="middle">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'docName'">
                <div style="display: flex; align-items: center; gap: 8px">
                  <FileTextOutlined style="color: #1677ff" />
                  <span>{{ record.docName }}</span>
                </div>
              </template>
              <template v-else-if="column.key === 'category'">
                <a-tag>{{ record.category || '未分类' }}</a-tag>
              </template>
              <template v-else-if="column.key === 'status'">
                <a-switch
                  :checked="record.status === 1"
                  :disabled="!canManage || switchingId === record.id"
                  checked-children="启用"
                  un-checked-children="停用"
                  @change="(v: any) => onToggle(record, !!v)"
                />
              </template>
              <template v-else-if="column.key === 'chunkCount'">
                {{ record.chunkCount ?? 0 }}
              </template>
              <template v-else-if="column.key === 'contentLength'">
                {{ record.contentLength ?? 0 }} 字
              </template>
              <template v-else-if="column.key === 'version'">
                v{{ record.version ?? 1 }}
              </template>
              <template v-else-if="column.key === 'updateTime'">
                {{ formatTime(record.updateTime, 'MM-DD HH:mm') }}
              </template>
              <template v-else-if="column.key === 'action'">
                <a-space :size="4">
                  <a-button
                    v-if="canManage"
                    type="link"
                    size="small"
                    :loading="reindexingId === record.id"
                    @click="onReindex(record)"
                  >
                    重索引
                  </a-button>
                  <a-popconfirm
                    v-if="canManage"
                    title="确定删除该文档及其向量数据吗？"
                    ok-text="删除"
                    cancel-text="取消"
                    @confirm="onDelete(record)"
                  >
                    <a-button type="link" size="small" danger>删除</a-button>
                  </a-popconfirm>
                </a-space>
              </template>
            </template>
            <template #emptyText>
              <a-empty :description="docKeyword ? '无匹配文档，可清空筛选查看全部' : '知识库暂无文档，上传运维手册或 FAQ 开始使用'" />
            </template>
          </a-table>
        </a-card>
      </a-col>

      <a-col :xs="24" :xl="9">
        <a-card :bordered="false" title="检索测试">
          <template #extra>
            <a-tag color="purple">RRF 混合检索</a-tag>
          </template>
          <a-textarea
            v-model:value="searchQuestion"
            :rows="3"
            placeholder="输入问题验证召回效果，例如：VPN 连不上怎么处理？"
            :maxlength="500"
          />
          <div style="margin-top: 10px; display: flex; justify-content: space-between; align-items: center">
            <span class="text-muted" style="font-size: 12px">返回 Top-{{ topK }} 相关片段</span>
            <a-button type="primary" :loading="searching" @click="onSearch"><SearchOutlined /> 检索</a-button>
          </div>

          <a-divider style="margin: 14px 0" />
          <a-empty v-if="!searched" description="输入问题后查看召回的片段与得分" :image-style="{ height: '48px' }" />
          <a-empty v-else-if="!hits.length" description="未检索到相关片段" :image-style="{ height: '48px' }" />
          <div v-for="(h, i) in hits" :key="i" class="hit-item">
            <div class="hit-head">
              <a-tag color="blue" style="margin: 0">{{ h.doc_name }}</a-tag>
              <span class="text-muted" style="font-size: 12px">
                片段 #{{ h.chunk_index }} · 得分 {{ Number(h.score || 0).toFixed(4) }}
              </span>
            </div>
            <div class="hit-content text-pre">{{ h.content }}</div>
          </div>
        </a-card>
      </a-col>
    </a-row>

    <!-- 上传弹窗 -->
    <a-modal v-model:open="rejectOpen" title="驳回知识草稿" :confirm-loading="rejecting" ok-text="确认驳回" @ok="confirmReject">
      <a-form layout="vertical">
        <a-form-item label="草稿名称">
          <a-input :value="rejectTarget?.docName" disabled />
        </a-form-item>
        <a-form-item label="驳回原因">
          <a-textarea v-model:value="rejectRemark" :rows="3" :maxlength="500" placeholder="说明需要补充或修正的内容" />
        </a-form-item>
      </a-form>
    </a-modal>

    <a-modal v-model:open="uploadOpen" title="上传知识库文档" :confirm-loading="uploading" ok-text="上传并向量化" @ok="doUpload">
      <a-form layout="vertical">
        <a-form-item label="文档分类" required>
          <a-select v-model:value="uploadCategory" placeholder="请选择分类">
            <a-select-option v-for="c in CATEGORY_OPTIONS" :key="c" :value="c">{{ c }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="文档文件" required>
          <a-upload-dragger
            :file-list="fileList"
            :before-upload="beforeUpload"
            :max-count="1"
            accept=".txt,.md,.markdown,.pdf,.docx"
            @remove="onRemoveFile"
          >
            <p class="ant-upload-drag-icon"><InboxOutlined /></p>
            <p class="ant-upload-text">点击或拖拽文件到此处上传</p>
            <p class="ant-upload-hint">支持 .txt / .md / .pdf / .docx，建议单个文件不超过 10MB</p>
          </a-upload-dragger>
        </a-form-item>
        <a-alert type="info" show-icon message="上传后后端会解析文本、切分并写入 Qdrant；同名文档会覆盖旧版本" />
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { message, Modal } from 'ant-design-vue'
import {
  ReloadOutlined,
  UploadOutlined,
  FileTextOutlined,
  SearchOutlined,
  InboxOutlined,
} from '@ant-design/icons-vue'
import { useUserStore } from '@/stores/user'
import { kbApi } from '@/api'
import { CATEGORY_OPTIONS, formatTime } from '@/utils/format'

const route = useRoute()
const userStore = useUserStore()
const canManage = computed(() => userStore.hasPerm('kb:manage'))
const canReview = computed(() => userStore.hasPerm('kb:review'))

// 文档列表本地筛选：支持全局搜索跳转后自动定位（?keyword=文档名）
const docKeyword = ref('')
const filteredDocs = computed(() => {
  const kw = docKeyword.value.trim().toLowerCase()
  if (!kw) return docs.value
  return docs.value.filter(
    (d: any) => (d.docName || '').toLowerCase().includes(kw) || (d.category || '').toLowerCase().includes(kw)
  )
})
watch(
  () => route.query.keyword,
  (val) => {
    docKeyword.value = val ? String(val) : ''
  },
  { immediate: true }
)

// ---------- 知识缺口（v3.3） ----------
const gaps = ref<any[]>([])
const gapLoading = ref(false)
const gapColumns = [
  { title: '用户问题', dataIndex: 'question', key: 'question', ellipsis: true },
  { title: '最高相关度', key: 'score', width: 100 },
  { title: '提问人', dataIndex: 'userName', key: 'userName', width: 100 },
  { title: '时间', key: 'createTime', width: 110 },
  { title: '操作', key: 'action', width: 100 },
]

async function loadGaps() {
  if (!canReview.value) return
  gapLoading.value = true
  try {
    const list: any = await kbApi.gaps()
    gaps.value = list || []
  } finally {
    gapLoading.value = false
  }
}

async function onResolveGap(record: any) {
  await kbApi.resolveGap(record.id)
  message.success('已标记为已处理')
  await loadGaps()
}

// ---------- 待审核草稿（v3.1） ----------
const drafts = ref<any[]>([])
const draftLoading = ref(false)
const draftColumns = [
  { title: '草稿名称', key: 'docName', ellipsis: true },
  { title: '分类', dataIndex: 'category', key: 'category', width: 110 },
  { title: '来源', key: 'source', width: 140 },
  { title: '提交人', dataIndex: 'uploaderName', key: 'uploaderName', width: 100 },
  { title: '操作', key: 'action', width: 120 },
]

function sourceLabel(type: string) {
  return type === 'PROBLEM' ? '问题沉淀' : type === 'TICKET' ? '工单沉淀' : '手工上传'
}

async function loadDrafts() {
  if (!canReview.value) return
  draftLoading.value = true
  try {
    const list: any = await kbApi.drafts()
    drafts.value = list || []
  } finally {
    draftLoading.value = false
  }
}

async function onApprove(record: any) {
  await kbApi.approve(record.id)
  message.success('审核通过，文档已发布并写入向量库')
  await Promise.all([load(), loadDrafts()])
}

const rejectOpen = ref(false)
const rejecting = ref(false)
const rejectTarget = ref<any>(null)
const rejectRemark = ref('')

function openReject(record: any) {
  rejectTarget.value = record
  rejectRemark.value = ''
  rejectOpen.value = true
}

async function confirmReject() {
  if (!rejectRemark.value.trim()) {
    message.warning('请填写驳回原因')
    return
  }
  rejecting.value = true
  try {
    await kbApi.reject(rejectTarget.value.id, rejectRemark.value.trim())
    message.success('已驳回')
    rejectOpen.value = false
    await loadDrafts()
  } finally {
    rejecting.value = false
  }
}

const loading = ref(false)
const docs = ref<any[]>([])
const switchingId = ref<number | null>(null)
const reindexingId = ref<number | null>(null)

const columns = [
  { title: '文档名称', key: 'docName', ellipsis: true },
  { title: '分类', key: 'category', width: 110 },
  { title: '状态', key: 'status', width: 96 },
  { title: '切片数', key: 'chunkCount', width: 78 },
  { title: '原文长度', key: 'contentLength', width: 96 },
  { title: '版本', key: 'version', width: 64 },
  { title: '更新时间', key: 'updateTime', width: 104 },
  { title: '操作', key: 'action', width: 130 },
]

async function load() {
  loading.value = true
  try {
    const list: any = await kbApi.list()
    docs.value = list || []
  } finally {
    loading.value = false
  }
}

async function onToggle(record: any, checked: boolean) {
  // 停用会立即从向量库移除，AI 助手将检索不到该文档，属于影响面较大的操作，先二次确认
  if (!checked) {
    try {
      await new Promise<void>((resolve, reject) => {
        Modal.confirm({
          title: '停用文档',
          content: `停用「${record.docName}」后会从向量库移除，AI 助手将不再检索到该文档，确定停用吗？`,
          okText: '停用',
          okType: 'danger',
          cancelText: '取消',
          onOk: () => resolve(),
          onCancel: () => reject(new Error('cancel')),
        })
      })
    } catch (e) {
      return
    }
  }
  switchingId.value = record.id
  try {
    await kbApi.setStatus(record.id, checked ? 1 : 0)
    record.status = checked ? 1 : 0
    message.success(checked ? '文档已启用并重建向量' : '文档已停用并从向量库移除')
  } finally {
    switchingId.value = null
  }
}

async function onReindex(record: any) {
  reindexingId.value = record.id
  try {
    const res: any = await kbApi.reindex(record.id)
    message.success(`重索引完成，当前 ${res?.chunks ?? record.chunkCount} 个切片`)
    await load()
  } finally {
    reindexingId.value = null
  }
}

async function onDelete(record: any) {
  await kbApi.remove(record.id)
  message.success('文档已删除')
  await load()
}

// ---------- 上传 ----------
const uploadOpen = ref(false)
const uploading = ref(false)
const uploadCategory = ref<string>('其他')
const fileList = ref<any[]>([])
let pendingFile: File | null = null

function beforeUpload(file: File) {
  const maxSize = 10 * 1024 * 1024
  if (file.size > maxSize) {
    message.error('文件大小不能超过 10MB')
    return false
  }
  pendingFile = file
  fileList.value = [{ uid: file.uid || String(Date.now()), name: file.name, status: 'done' }]
  // 返回 false 阻止默认上传，提交时统一调用业务接口
  return false
}

function onRemoveFile() {
  pendingFile = null
  fileList.value = []
}

async function doUpload() {
  if (!pendingFile) {
    message.warning('请选择要上传的文档')
    return
  }
  uploading.value = true
  try {
    const res: any = await kbApi.upload(pendingFile, uploadCategory.value)
    message.success(`上传成功，已切分为 ${res?.chunks ?? 0} 个片段`)
    uploadOpen.value = false
    pendingFile = null
    fileList.value = []
    await load()
  } finally {
    uploading.value = false
  }
}

// ---------- 检索测试 ----------
const searchQuestion = ref('')
const searching = ref(false)
const searched = ref(false)
const hits = ref<any[]>([])
const topK = 5

async function onSearch() {
  const q = searchQuestion.value.trim()
  if (!q) {
    message.warning('请输入检索问题')
    return
  }
  searching.value = true
  try {
    const res: any = await kbApi.search(q, topK)
    hits.value = res || []
    searched.value = true
  } finally {
    searching.value = false
  }
}

onMounted(() => {
  load()
  loadDrafts()
  loadGaps()
})
</script>

<style scoped>
.hit-item {
  padding: 10px 0;
  border-bottom: 1px dashed #f0f0f0;
}

.hit-item:last-child {
  border-bottom: none;
}

.hit-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
  flex-wrap: wrap;
}

.hit-content {
  font-size: 12px;
  color: rgba(0, 0, 0, 0.65);
  background: #fafafa;
  border-radius: 6px;
  padding: 8px 10px;
}
</style>
