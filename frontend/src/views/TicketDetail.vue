<template>
  <div class="page">
    <div class="page-header">
      <div style="display: flex; align-items: center; gap: 12px; flex-wrap: wrap">
        <a-button @click="goBack"><ArrowLeftOutlined /> 返回</a-button>
        <div>
          <h2 class="page-title">
            #{{ ticket?.id }} {{ ticket?.title || '工单详情' }}
          </h2>
          <div style="margin-top: 6px">
            <a-space wrap v-if="ticket">
              <a-tag :color="statusMeta(ticket.status).color">{{ statusMeta(ticket.status).label }}</a-tag>
              <a-tag :color="priorityMeta(ticket.priority).color">{{ priorityMeta(ticket.priority).label }}优先级</a-tag>
              <a-tag v-if="ticket.category" color="geekblue">{{ ticket.category }}</a-tag>
              <a-tag :color="slaMeta(ticket.slaStatus).color">SLA {{ slaMeta(ticket.slaStatus).label }}</a-tag>
              <a-tag v-if="ticket.source === 'AI'" color="purple">AI 来源</a-tag>
              <a-tag v-if="ticket.source === 'ALERT'" color="red">监控告警</a-tag>
              <a-tag v-if="ticket.catalogName" color="cyan">服务目录：{{ ticket.catalogName }}</a-tag>
              <a-tag v-if="ticket.approvalStatus === 1" color="orange">服务申请审批中</a-tag>
              <a-tag v-if="ticket.approvalStatus === 2" color="red">审批驳回</a-tag>
              <a-tag v-if="ticket.parentId" color="blue">子任务（父单 #{{ ticket.parentId }}）</a-tag>
              <a-tag v-if="ticket.mergeIntoId" color="default">已合并至 #{{ ticket.mergeIntoId }}</a-tag>
            </a-space>
          </div>
        </div>
      </div>
      <a-space wrap v-if="ticket">
        <a-button v-if="canGrab" type="primary" :loading="acting" @click="onGrab">
          <ThunderboltOutlined /> 抢单
        </a-button>
        <a-button v-if="canAssign" @click="openAction('assign')"><UserAddOutlined /> 指派</a-button>
        <a-button v-if="canTransfer" @click="openAction('transfer')"><SwapOutlined /> 转派</a-button>
        <a-button v-if="canResolve" type="primary" @click="openAction('resolve')"><CheckOutlined /> 提交解决</a-button>
        <a-button v-if="canAccept" type="primary" @click="openAction('accept')"><CheckCircleOutlined /> 验收通过</a-button>
        <a-button v-if="canReject" danger @click="openAction('reject')"><CloseCircleOutlined /> 驳回</a-button>
        <a-button v-if="canClose" @click="openAction('close')">{{ ticket.status === 0 ? '取消工单' : '关闭工单' }}</a-button>
        <a-button v-if="canReopen" @click="openAction('reopen')"><RollbackOutlined /> 重开</a-button>
        <a-button v-if="canRate" type="primary" ghost @click="openAction('rate')"><StarOutlined /> 评价</a-button>
        <a-button v-if="canAutoAssign" :loading="acting" @click="onAutoAssign">
          <ThunderboltOutlined /> 智能派单
        </a-button>
        <a-button v-if="canToKb" :loading="toKbLoading" @click="onToKb"><BookOutlined /> 沉淀为知识</a-button>
        <a-button v-if="canClassify" :loading="classifying" @click="onClassify"><RobotOutlined /> AI 重新分类</a-button>
      </a-space>
    </div>

    <a-spin :spinning="loading">
      <a-row :gutter="16" v-if="ticket">
        <a-col :xs="24" :lg="15">
          <a-card :bordered="false" title="问题描述" style="margin-bottom: 16px">
            <div class="text-pre">{{ ticket.description }}</div>
            <a-divider style="margin: 16px 0 12px" />
            <div class="section-title" style="margin-bottom: 8px">
              <span>附件（{{ (ticket.attachments || []).length }}）</span>
              <a-upload v-if="canUpload" :show-upload-list="false" :before-upload="onUpload">
                <a-button size="small" :loading="uploading"><PaperClipOutlined /> 上传附件</a-button>
              </a-upload>
            </div>
            <a-empty
              v-if="!(ticket.attachments || []).length"
              description="暂无附件"
              :image-style="{ height: '40px' }"
            />
            <div v-for="a in ticket.attachments || []" :key="a.id" class="attachment-item">
              <FileOutlined style="color: #1677ff" />
              <a class="clickable" @click="downloadAttachment(a)">{{ a.fileName }}</a>
              <span class="text-muted" style="font-size: 12px">{{ formatTime(a.createTime, 'MM-DD HH:mm') }}</span>
            </div>
          </a-card>

          <a-card :bordered="false" title="沟通记录" style="margin-bottom: 16px">
            <a-empty v-if="!comments.length" description="暂无回复，写下第一条沟通记录吧" />
            <div v-for="c in comments" :key="c.id" class="comment-item">
              <div class="comment-head">
                <a-avatar :size="26" :style="{ background: c.internal ? '#fa8c16' : '#1677ff' }">
                  {{ (c.nickname || c.username || 'U').slice(0, 1) }}
                </a-avatar>
                <span class="comment-author">{{ c.nickname || c.username }}</span>
                <a-tag :color="roleMeta(c.role).color" style="margin: 0">{{ c.roleName || roleMeta(c.role).label }}</a-tag>
                <a-tag v-if="c.internal" color="orange">内部备注</a-tag>
                <span class="text-muted comment-time">{{ formatTime(c.createTime) }}</span>
              </div>
              <div class="text-pre comment-content" :class="{ internal: c.internal }">{{ c.content }}</div>
            </div>

            <div v-if="userStore.hasPerm('ticket:comment')" class="comment-editor">
              <a-textarea
                v-model:value="commentText"
                :rows="3"
                :maxlength="2000"
                show-count
                placeholder="输入回复内容，@用户名 可提醒相关人员；支持从 AI 回复草稿一键填入"
              />
              <div class="comment-editor-foot">
                <a-checkbox v-if="userStore.hasPerm('ticket:comment:internal')" v-model:checked="commentInternal">
                  内部备注（仅内部人员可见，不通知报单人）
                </a-checkbox>
                <a-button type="primary" :loading="commentSubmitting" @click="submitComment">
                  <SendOutlined /> 发送
                </a-button>
              </div>
            </div>
          </a-card>

          <a-card :bordered="false" title="处理时间线">
            <a-empty v-if="!(ticket.logs || []).length" description="暂无处理记录" :image-style="{ height: '40px' }" />
            <div class="timeline-wrap">
              <a-timeline v-if="(ticket.logs || []).length">
                <a-timeline-item v-for="log in ticket.logs" :key="log.id" :color="logColor(log.operation)">
                  <div class="log-title">
                    <span style="font-weight: 500">{{ log.operationName || log.operation }}</span>
                    <span class="text-muted" style="margin-left: 8px; font-size: 12px">
                      {{ log.operatorName || '系统' }} · {{ formatTime(log.createTime) }}
                    </span>
                  </div>
                  <div v-if="log.remark" class="text-muted" style="font-size: 12px; margin-top: 2px">{{ log.remark }}</div>
                </a-timeline-item>
              </a-timeline>
            </div>
          </a-card>
        </a-col>

        <a-col :xs="24" :lg="9">
          <!-- SLA 卡片 -->
          <a-card :bordered="false" class="sla-card" style="margin-bottom: 16px">
            <div class="sla-row">
              <div>
                <div class="text-muted" style="font-size: 12px">SLA 状态</div>
                <a-tag :color="slaMeta(ticket.slaStatus).color" style="margin-top: 4px; font-size: 14px; padding: 2px 10px">
                  {{ slaMeta(ticket.slaStatus).label }}
                </a-tag>
              </div>
              <div style="text-align: right">
                <div class="text-muted" style="font-size: 12px">截止时间</div>
                <div style="font-weight: 600; margin-top: 4px">{{ formatTime(ticket.dueTime) }}</div>
              </div>
            </div>
            <div v-if="ticket.dueTime && ticket.status < 3" class="sla-countdown" :class="{ danger: ticket.slaStatus === 2 }">
              <FieldTimeOutlined /> {{ slaCountdown(ticket.dueTime) }}
            </div>
            <div v-if="ticket.satisfaction" class="sla-rate">
              <span class="text-muted" style="font-size: 12px; margin-right: 8px">满意度</span>
              <a-rate :value="ticket.satisfaction" disabled />
              <a-tag v-if="ticket.satisfactionTags" style="margin-left: 8px">{{ ticket.satisfactionTags }}</a-tag>
            </div>
          </a-card>

          <!-- 工单属性 -->
          <a-card :bordered="false" title="工单属性" size="small" style="margin-bottom: 16px">
            <a-descriptions :column="1" size="small">
              <a-descriptions-item label="报单人">
                {{ ticket.creatorName || '-' }}
                <span class="text-muted" style="font-size: 12px">（{{ formatTime(ticket.createTime) }}）</span>
              </a-descriptions-item>
              <a-descriptions-item label="处理人">{{ ticket.handlerName || '未指派' }}</a-descriptions-item>
              <a-descriptions-item label="处理组">{{ ticket.groupName || '未分组' }}</a-descriptions-item>
              <a-descriptions-item label="AI 分类">
                <span v-if="ticket.category">{{ ticket.category }}</span>
                <span v-else class="text-muted">待分类</span>
                <a-tag v-if="ticket.categoryConfidence != null" color="blue" style="margin-left: 6px">
                  置信度 {{ percent(ticket.categoryConfidence) }}
                </a-tag>
                <a-tag v-if="ticket.aiSuggestedGroup" style="margin-left: 6px">
                  推荐组 #{{ ticket.aiSuggestedGroup }}
                </a-tag>
              </a-descriptions-item>
              <a-descriptions-item label="首次响应">{{ formatTime(ticket.firstResponseTime) }}</a-descriptions-item>
              <a-descriptions-item label="解决时间">{{ formatTime(ticket.resolvedTime) }}</a-descriptions-item>
              <a-descriptions-item label="重开次数">{{ ticket.reopenCount ?? 0 }}</a-descriptions-item>
              <a-descriptions-item label="来源">{{ ticket.source || 'WEB' }}</a-descriptions-item>
              <a-descriptions-item v-if="ticket.catalogName" label="服务目录">{{ ticket.catalogName }}</a-descriptions-item>
            </a-descriptions>
          </a-card>

          <!-- AI 助手面板 -->
          <a-card v-if="userStore.hasPerm('chat:use')" :bordered="false" title="AI 数字员工" size="small" style="margin-bottom: 16px">
            <template #extra>
              <a-tag color="purple">RAG + DeepSeek</a-tag>
            </template>
            <a-space wrap style="margin-bottom: 12px">
              <a-button size="small" :loading="aiLoading.suggestion" @click="loadSuggestion">
                <BulbOutlined /> 处理建议
              </a-button>
              <a-button size="small" :loading="aiLoading.similar" @click="loadSimilar">
                <HistoryOutlined /> 相似工单
              </a-button>
              <a-button size="small" :loading="aiLoading.summary" @click="loadSummary">
                <FileTextOutlined /> 生成摘要
              </a-button>
              <a-button size="small" :loading="aiLoading.draft" @click="loadDraft">
                <EditOutlined /> 回复草稿
              </a-button>
            </a-space>

            <div v-if="ticket.aiSummary" class="ai-block">
              <div class="ai-block-title">AI 摘要</div>
              <div class="text-pre">{{ ticket.aiSummary }}</div>
            </div>

            <div v-if="ai.suggestion" class="ai-block">
              <div class="ai-block-title">处理建议 <a-tag v-if="ai.suggestionMock" style="margin-left: 6px">Mock</a-tag></div>
              <div class="text-pre">{{ ai.suggestion }}</div>
              <template v-if="(ai.steps || []).length">
                <div class="ai-block-title" style="margin-top: 8px">建议步骤</div>
                <ol class="ai-steps">
                  <li v-for="(s, idx) in ai.steps" :key="idx">{{ s }}</li>
                </ol>
              </template>
              <template v-if="(ai.sources || []).length">
                <div class="ai-block-title" style="margin-top: 8px">知识库引用</div>
                <div v-for="(src, idx) in ai.sources" :key="idx" class="ai-source">
                  <FileTextOutlined /> {{ src.doc_name }}
                  <span class="text-muted">· 片段 {{ src.chunk_index }} · 相关度 {{ Number(src.score || 0).toFixed(3) }}</span>
                  <div v-if="src.snippet" class="text-muted" style="font-size: 12px">{{ src.snippet }}</div>
                </div>
              </template>
            </div>

            <div v-if="ai.similar.length" class="ai-block">
              <div class="ai-block-title">相似已解决工单</div>
              <div v-for="(s, idx) in ai.similar" :key="idx" class="ai-source">
                <a v-if="s.ticket_id" class="clickable" @click="router.push(`/tickets/${s.ticket_id}`)">
                  #{{ s.ticket_id }} {{ s.title }}
                </a>
                <span v-else>{{ s.title }}</span>
                <span v-if="s.score != null" class="text-muted"> · 相似度 {{ Number(s.score).toFixed(3) }}</span>
                <div v-if="s.content" class="text-muted" style="font-size: 12px">{{ s.content }}</div>
              </div>
            </div>

            <div v-if="ai.draft" class="ai-block">
              <div class="ai-block-title">
                回复草稿
                <a-tag v-if="ai.draftMock" style="margin-left: 6px">Mock</a-tag>
                <a-button type="link" size="small" style="float: right" @click="applyDraft">填入回复框</a-button>
              </div>
              <div class="text-pre">{{ ai.draft }}</div>
            </div>

            <div v-if="!ticket.aiSummary && !ai.suggestion && !ai.similar.length && !ai.draft" class="text-muted" style="font-size: 12px">
              点击上方按钮，AI 会结合知识库与历史工单给出辅助结论。
            </div>
          </a-card>

          <!-- 关联、子任务与合并（v3.1） -->
          <a-card :bordered="false" title="关联与子任务" style="margin-bottom: 16px">
            <template #extra>
              <a-space v-if="canLink && !ticket.mergeIntoId">
                <a-button size="small" @click="openRelationModal"><LinkOutlined /> 添加关联</a-button>
                <a-button size="small" @click="openChildModal"><PlusOutlined /> 创建子任务</a-button>
                <a-button size="small" danger @click="openMergeModal"><MergeCellsOutlined /> 合并</a-button>
              </a-space>
            </template>

            <a-alert
              v-if="relations.mergedInto"
              type="warning"
              show-icon
              style="margin-bottom: 12px"
              :message="`该工单已合并至 #${relations.mergedInto.id}「${relations.mergedInto.title}」，仅可查看与评价`"
            >
              <template #action>
                <a-button size="small" type="link" @click="goTicket(relations.mergedInto.id)">查看主单</a-button>
              </template>
            </a-alert>

            <div v-if="(relations.mergedFrom || []).length" style="margin-bottom: 12px">
              <span class="text-muted" style="font-size: 12px">已合并到本单的重复工单：</span>
              <a-tag v-for="m in relations.mergedFrom" :key="m.id" style="cursor: pointer" @click="goTicket(m.id)">
                #{{ m.id }} {{ m.title }}
              </a-tag>
            </div>

            <div class="section-title" style="margin-bottom: 8px">关联工单（{{ (relations.relations || []).length }}）</div>
            <a-empty v-if="!(relations.relations || []).length" description="暂无关联工单" :image-style="{ height: '36px' }" />
            <div v-for="r in relations.relations || []" :key="r.id" class="rel-item">
              <a-tag :color="r.direction === 'OUT' ? 'blue' : 'purple'">{{ r.direction === 'OUT' ? '本单关联' : '被关联' }}</a-tag>
              <a-tag>{{ r.relationTypeName }}</a-tag>
              <a class="clickable" @click="goTicket(r.relatedTicketId)">#{{ r.relatedTicketId }} {{ r.title }}</a>
              <a-tag :color="statusMeta(r.status).color" style="margin-left: 6px">{{ r.statusName }}</a-tag>
              <a-button v-if="canLink && r.direction === 'OUT'" type="link" size="small" danger @click="onRemoveRelation(r)">取消关联</a-button>
            </div>

            <div class="section-title" style="margin: 16px 0 8px">
              子任务（{{ relations.childrenDone || 0 }}/{{ relations.childrenTotal || 0 }} 已完成）
            </div>
            <a-progress
              v-if="(relations.childrenTotal || 0) > 0"
              :percent="Math.round(((relations.childrenDone || 0) * 100) / relations.childrenTotal)"
              size="small"
              style="margin-bottom: 8px"
            />
            <a-empty v-if="!(relations.children || []).length" description="暂无子任务" :image-style="{ height: '36px' }" />
            <div v-for="c in relations.children || []" :key="c.id" class="rel-item">
              <a-tag :color="statusMeta(c.status).color">{{ c.statusName }}</a-tag>
              <a class="clickable" @click="goTicket(c.id)">#{{ c.id }} {{ c.title }}</a>
              <span class="text-muted" style="font-size: 12px; margin-left: 8px">
                {{ c.handlerName ? `处理人：${c.handlerName}` : '未指派' }}
              </span>
            </div>
          </a-card>

          <!-- 自动化执行记录（v3.1） -->
          <a-card v-if="userStore.hasPerm('automation:view')" :bordered="false" title="自动化执行记录" style="margin-bottom: 16px">
            <a-empty v-if="!autoLogs.length" description="暂无自动化执行记录" :image-style="{ height: '36px' }" />
            <div v-for="l in autoLogs" :key="l.id" class="rel-item">
              <a-tag :color="l.success === 1 ? 'green' : 'red'">{{ l.success === 1 ? '成功' : '失败' }}</a-tag>
              <span style="font-weight: 500">{{ l.ruleName }}</span>
              <span class="text-muted" style="font-size: 12px; margin-left: 8px">{{ l.actionResult }}</span>
              <span class="text-muted" style="font-size: 12px; margin-left: 8px">{{ formatTime(l.createTime, 'MM-DD HH:mm') }}</span>
            </div>
          </a-card>
        </a-col>
      </a-row>
    </a-spin>

    <!-- 动作弹窗：指派/转派/解决/验收/驳回/关闭/重开/评价 -->
    <a-modal
      v-model:open="actionOpen"
      :title="actionTitle"
      :confirm-loading="acting"
      @ok="submitAction"
    >
      <a-form layout="vertical">
        <template v-if="actionMode === 'assign' || actionMode === 'transfer'">
          <a-form-item label="工程师">
            <a-select
              v-model:value="actionForm.handlerId"
              placeholder="选择工程师（与处理组至少填一项）"
              allow-clear
              show-search
              option-filter-prop="label"
            >
              <a-select-option v-for="u in engineers" :key="u.id" :value="u.id" :label="u.nickname || u.username">
                {{ u.nickname || u.username }}（{{ u.deptName || '未分组' }}）
              </a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item label="处理组">
            <a-select v-model:value="actionForm.groupId" placeholder="选择处理组" allow-clear>
              <a-select-option v-for="d in depts" :key="d.id" :value="d.id">{{ d.name }}</a-select-option>
            </a-select>
          </a-form-item>
        </template>
        <template v-if="actionMode === 'rate'">
          <a-form-item label="满意度评分">
            <a-rate v-model:value="actionForm.satisfaction" />
          </a-form-item>
          <a-form-item label="评价标签（可选）">
            <a-select v-model:value="actionForm.tags" mode="tags" placeholder="例如：响应迅速、解决彻底" :max-tag-count="3" />
          </a-form-item>
        </template>
        <a-form-item v-else :label="actionMode === 'rate' ? '' : '备注'">
          <a-textarea
            v-if="actionMode !== 'rate'"
            v-model:value="actionForm.remark"
            :rows="3"
            :maxlength="500"
            show-count
            :placeholder="remarkPlaceholder"
          />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 添加关联 -->
    <a-modal v-model:open="relationOpen" title="添加关联工单" :confirm-loading="relSaving" @ok="submitRelation">
      <a-form layout="vertical">
        <a-form-item label="关联工单 ID" required>
          <a-input-number v-model:value="relationForm.relatedTicketId" :min="1" style="width: 100%" placeholder="输入要关联的工单 ID" />
        </a-form-item>
        <a-form-item label="关联类型">
          <a-select v-model:value="relationForm.relationType">
            <a-select-option :value="0">相关关联</a-select-option>
            <a-select-option :value="1">重复工单</a-select-option>
            <a-select-option :value="2">被阻塞</a-select-option>
          </a-select>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 创建子任务 -->
    <a-modal v-model:open="childOpen" title="创建子任务" :confirm-loading="childSaving" @ok="submitChild">
      <a-form layout="vertical">
        <a-form-item label="子任务标题" required>
          <a-input v-model:value="childForm.title" :maxlength="200" placeholder="例如：为新员工开通 VPN 账号" />
        </a-form-item>
        <a-form-item label="子任务描述" required>
          <a-textarea v-model:value="childForm.description" :rows="3" placeholder="说明子任务的具体要求" />
        </a-form-item>
        <a-row :gutter="16">
          <a-col :span="12">
            <a-form-item label="优先级">
              <a-select v-model:value="childForm.priority">
                <a-select-option v-for="p in PRIORITY_OPTIONS" :key="p.value" :value="p.value">{{ p.label }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="指派工程师（可选）">
              <a-select v-model:value="childForm.handlerId" allow-clear placeholder="不选则进入抢单池">
                <a-select-option v-for="u in engineers" :key="u.id" :value="u.id">{{ u.nickname || u.username }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
        </a-row>
      </a-form>
    </a-modal>

    <!-- 合并工单 -->
    <a-modal v-model:open="mergeOpen" title="合并到主工单" :confirm-loading="mergeSaving" ok-text="确认合并" @ok="submitMerge">
      <a-alert
        type="warning"
        show-icon
        style="margin-bottom: 12px"
        message="合并后本单将关闭并指向主工单，仅保留查看与评价操作，请确认目标主工单。"
      />
      <a-form layout="vertical">
        <a-form-item label="目标主工单 ID" required>
          <a-input-number v-model:value="mergeForm.targetTicketId" :min="1" style="width: 100%" placeholder="输入主工单 ID" />
        </a-form-item>
        <a-form-item label="合并说明">
          <a-textarea v-model:value="mergeForm.remark" :rows="2" placeholder="例如：与主单为同一故障，合并跟踪" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import {
  ArrowLeftOutlined,
  ThunderboltOutlined,
  UserAddOutlined,
  SwapOutlined,
  CheckOutlined,
  CheckCircleOutlined,
  CloseCircleOutlined,
  RollbackOutlined,
  StarOutlined,
  RobotOutlined,
  PaperClipOutlined,
  FileOutlined,
  SendOutlined,
  FieldTimeOutlined,
  BulbOutlined,
  HistoryOutlined,
  FileTextOutlined,
  EditOutlined,
  BookOutlined,
  LinkOutlined,
  PlusOutlined,
  MergeCellsOutlined,
} from '@ant-design/icons-vue'
import { useUserStore } from '@/stores/user'
import { useGrabStore } from '@/stores/grab'
import { automationApi, deptApi, ticketApi, userApi } from '@/api'
import {
  PRIORITY_OPTIONS,
  formatTime,
  percent,
  priorityMeta,
  roleMeta,
  slaCountdown,
  slaMeta,
  statusMeta,
} from '@/utils/format'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const grabStore = useGrabStore()

const ticketId = computed(() => Number(route.params.id))
const ticket = ref<any>(null)
const comments = ref<any[]>([])
const loading = ref(false)
const acting = ref(false)
const classifying = ref(false)
const uploading = ref(false)
const commentText = ref('')
const commentInternal = ref(false)
const commentSubmitting = ref(false)

const depts = ref<any[]>([])
const engineers = ref<any[]>([])

const currentUserId = computed(() => userStore.user?.id)
const isCreator = computed(() => ticket.value && ticket.value.creatorId === currentUserId.value)
const isHandler = computed(() => ticket.value && ticket.value.handlerId === currentUserId.value)
const isManager = computed(() => userStore.isManager)

// ---------- 按钮可见性（权限点 + 状态 + 归属，最终以后端校验为准） ----------
const inApproval = computed(() => ticket.value?.approvalStatus === 1)
const canGrab = computed(
  () => ticket.value?.status === 0 && !ticket.value?.handlerId && !inApproval.value && userStore.hasPerm('ticket:grab')
)
const canAssign = computed(() => ticket.value?.status === 0 && !inApproval.value && userStore.hasPerm('ticket:assign'))
const canTransfer = computed(
  () => [0, 1].includes(ticket.value?.status) && !inApproval.value && userStore.hasPerm('ticket:transfer')
)
const canResolve = computed(
  () =>
    ticket.value?.status === 1 &&
    userStore.hasPerm('ticket:resolve') &&
    (isManager.value || isHandler.value)
)
const canAccept = computed(
  () =>
    ticket.value?.status === 2 &&
    userStore.hasPerm('ticket:accept') &&
    (isManager.value || isCreator.value)
)
const canReject = computed(() => canAccept.value)
const canClose = computed(
  () =>
    [0, 3].includes(ticket.value?.status) &&
    !inApproval.value &&
    userStore.hasPerm('ticket:close') &&
    (isManager.value || isCreator.value)
)
const canReopen = computed(
  () =>
    [3, 4].includes(ticket.value?.status) &&
    userStore.hasPerm('ticket:reopen') &&
    (isManager.value || isCreator.value)
)
const canRate = computed(
  () =>
    [3, 4].includes(ticket.value?.status) &&
    !ticket.value?.satisfaction &&
    (isManager.value || isCreator.value)
)
const canClassify = computed(
  () => userStore.hasPerm('ticket:update') || userStore.hasPerm('ticket:resolve')
)
const canUpload = computed(
  () => isManager.value || isCreator.value || isHandler.value
)
// v3.1：智能派单（待处理/处理中且未合并）、沉淀知识、关联操作
const canAutoAssign = computed(
  () =>
    [0, 1].includes(ticket.value?.status) &&
    !ticket.value?.mergeIntoId &&
    (userStore.hasPerm('ticket:assign') || userStore.hasPerm('automation:manage'))
)
const canToKb = computed(() => !!ticket.value && userStore.hasPerm('kb:review'))
const canLink = computed(() => !!ticket.value && !ticket.value.mergeIntoId && userStore.hasPerm('ticket:link'))

const relations = ref<any>({})
const autoLogs = ref<any[]>([])
const toKbLoading = ref(false)

// ---------- 数据加载 ----------
async function load() {
  if (!ticketId.value) return
  loading.value = true
  try {
    const [detail, cmts, rel] = await Promise.all([
      ticketApi.detail(ticketId.value),
      ticketApi.comments(ticketId.value),
      ticketApi.relations(ticketId.value),
    ])
    ticket.value = detail
    comments.value = cmts || []
    relations.value = rel || {}
    if (userStore.hasPerm('automation:view')) {
      loadAutoLogs()
    }
  } finally {
    loading.value = false
  }
}

async function loadAutoLogs() {
  try {
    const res: any = await automationApi.logs({ ticketId: ticketId.value, page: 1, size: 10 })
    autoLogs.value = res.records || []
  } catch (e) {
    autoLogs.value = []
  }
}

async function onAutoAssign() {
  acting.value = true
  try {
    const res: any = await ticketApi.autoAssign(ticketId.value)
    message.success(`已派单给 ${res.handlerName}（${res.reason}）`)
    await load()
  } finally {
    acting.value = false
  }
}

async function onToKb() {
  toKbLoading.value = true
  try {
    const res: any = await ticketApi.toKb(ticketId.value)
    message.success(`已生成知识草稿「${res.docName}」，等待审核发布`)
  } finally {
    toKbLoading.value = false
  }
}

function goTicket(id: number) {
  if (!id) return
  router.push(`/tickets/${id}`)
}

// ---------- 关联 / 子任务 / 合并 ----------
const relationOpen = ref(false)
const relSaving = ref(false)
const relationForm = reactive<{ relatedTicketId?: number; relationType: number }>({ relationType: 0 })

function openRelationModal() {
  relationForm.relatedTicketId = undefined
  relationForm.relationType = 0
  relationOpen.value = true
}

async function submitRelation() {
  if (!relationForm.relatedTicketId) {
    message.warning('请输入关联工单 ID')
    return
  }
  relSaving.value = true
  try {
    await ticketApi.addRelation(ticketId.value, {
      relatedTicketId: relationForm.relatedTicketId,
      relationType: relationForm.relationType,
    })
    message.success('关联已添加')
    relationOpen.value = false
    await load()
  } finally {
    relSaving.value = false
  }
}

async function onRemoveRelation(r: any) {
  await ticketApi.removeRelation(r.id)
  message.success('已取消关联')
  await load()
}

const childOpen = ref(false)
const childSaving = ref(false)
const childForm = reactive<{ title: string; description: string; priority: number; handlerId?: number }>({
  title: '',
  description: '',
  priority: 1,
  handlerId: undefined,
})

function openChildModal() {
  childForm.title = ''
  childForm.description = ''
  childForm.priority = ticket.value?.priority ?? 1
  childForm.handlerId = undefined
  if (!engineers.value.length) loadOptions()
  childOpen.value = true
}

async function submitChild() {
  if (!childForm.title.trim() || !childForm.description.trim()) {
    message.warning('请填写子任务标题与描述')
    return
  }
  childSaving.value = true
  try {
    const created: any = await ticketApi.createChild(ticketId.value, {
      title: childForm.title.trim(),
      description: childForm.description.trim(),
      priority: childForm.priority,
      handlerId: childForm.handlerId || undefined,
    })
    message.success(`子任务 #${created.id} 已创建`)
    childOpen.value = false
    await load()
  } finally {
    childSaving.value = false
  }
}

const mergeOpen = ref(false)
const mergeSaving = ref(false)
const mergeForm = reactive<{ targetTicketId?: number; remark: string }>({ remark: '' })

function openMergeModal() {
  mergeForm.targetTicketId = undefined
  mergeForm.remark = ''
  mergeOpen.value = true
}

async function submitMerge() {
  if (!mergeForm.targetTicketId) {
    message.warning('请输入目标主工单 ID')
    return
  }
  mergeSaving.value = true
  try {
    await ticketApi.merge(ticketId.value, {
      targetTicketId: mergeForm.targetTicketId,
      remark: mergeForm.remark,
    })
    message.success('工单已合并')
    mergeOpen.value = false
    await load()
  } finally {
    mergeSaving.value = false
  }
}

async function loadOptions() {
  try {
    const [d, u] = await Promise.all([deptApi.list(), userApi.options({ role: 2 })])
    depts.value = (d || []).filter((x: any) => x.enabled === 1)
    engineers.value = (u as any[]) || []
  } catch (e) {
    // 忽略下拉失败
  }
}

function goBack() {
  router.back()
}

// ---------- 抢单 ----------
async function onGrab() {
  acting.value = true
  try {
    await ticketApi.grab(ticketId.value)
    // 抢单走 MQ 异步落库，接口返回时详情可能仍是待处理，稍后再刷新一次
    message.success('抢单成功，落库处理中…')
    await load()
    setTimeout(() => load(), 800)
  } catch (e) {
    // 并发被抢/状态已变：刷新详情展示最新状态，避免按钮继续可点
    await load()
  } finally {
    acting.value = false
  }
}

// 抢单最终结果 SSE：只处理当前工单，成功/失败都刷新详情
watch(
  () => grabStore.lastResult,
  (res) => {
    if (!res || Number(res.ticketId) !== Number(ticketId.value)) return
    if (res.success) {
      message.success(`工单 #${res.ticketId} 抢单成功，已进入你的处理中`)
    } else {
      message.error(res.message || '抢单失败，请刷新后重试')
    }
    load()
  }
)

// ---------- 动作弹窗 ----------
type ActionMode = 'assign' | 'transfer' | 'resolve' | 'accept' | 'reject' | 'close' | 'reopen' | 'rate'
const actionOpen = ref(false)
const actionMode = ref<ActionMode>('assign')
const actionForm = reactive<{
  handlerId?: number
  groupId?: number
  remark: string
  satisfaction: number
  tags: string[]
}>({ handlerId: undefined, groupId: undefined, remark: '', satisfaction: 5, tags: [] })

const ACTION_TITLES: Record<ActionMode, string> = {
  assign: '指派工单',
  transfer: '转派工单',
  resolve: '提交解决',
  accept: '验收通过',
  reject: '驳回验收',
  close: '关闭工单',
  reopen: '重开工单',
  rate: '满意度评价',
}

const actionTitle = computed(() => {
  if (actionMode.value === 'close' && ticket.value?.status === 0) return '取消工单'
  return ACTION_TITLES[actionMode.value]
})

const remarkPlaceholder = computed(() => {
  switch (actionMode.value) {
    case 'resolve':
      return '请填写解决方案与验证方式，便于报单人验收'
    case 'reject':
      return '请说明驳回原因（必填建议）'
    case 'reopen':
      return '请说明重开原因'
    case 'close':
      return '关闭/取消说明（可选）'
    default:
      return '备注（可选）'
  }
})

function openAction(mode: ActionMode) {
  actionMode.value = mode
  actionForm.handlerId = undefined
  actionForm.groupId = undefined
  actionForm.remark = ''
  actionForm.satisfaction = 5
  actionForm.tags = []
  actionOpen.value = true
}

async function submitAction() {
  const mode = actionMode.value
  const id = ticketId.value
  if ((mode === 'assign' || mode === 'transfer') && !actionForm.handlerId && !actionForm.groupId) {
    message.warning('请选择工程师或处理组')
    return
  }
  if (mode === 'rate' && !actionForm.satisfaction) {
    message.warning('请选择评分')
    return
  }
  // 解决说明/驳回原因必填：后端缺省只写「问题已解决，请验收」，验收人与知识草稿都拿不到有效信息
  if (mode === 'resolve' && !actionForm.remark.trim()) {
    message.warning('请填写解决方案与验证方式，便于报单人验收和知识沉淀')
    return
  }
  if (mode === 'reject' && !actionForm.remark.trim()) {
    message.warning('请填写驳回原因，便于工程师定位问题')
    return
  }
  acting.value = true
  try {
    switch (mode) {
      case 'assign':
        await ticketApi.assign(id, {
          handlerId: actionForm.handlerId,
          groupId: actionForm.groupId,
          remark: actionForm.remark || undefined,
        })
        message.success('指派成功')
        break
      case 'transfer':
        await ticketApi.transfer(id, {
          handlerId: actionForm.handlerId,
          groupId: actionForm.groupId,
          remark: actionForm.remark || undefined,
        })
        message.success('转派成功')
        break
      case 'resolve':
        await ticketApi.resolve(id, actionForm.remark || undefined)
        message.success('已提交解决，等待报单人验收')
        break
      case 'accept':
        await ticketApi.accept(id, actionForm.remark || undefined)
        message.success('验收通过')
        break
      case 'reject':
        await ticketApi.reject(id, actionForm.remark || undefined)
        message.success('已驳回，工单回到处理中')
        break
      case 'close':
        await ticketApi.close(id, actionForm.remark || undefined)
        message.success(ticket.value?.status === 0 ? '工单已取消' : '工单已关闭')
        break
      case 'reopen':
        await ticketApi.reopen(id, actionForm.remark || undefined)
        message.success('工单已重新打开')
        break
      case 'rate':
        await ticketApi.rate(id, {
          satisfaction: actionForm.satisfaction,
          tags: actionForm.tags.join(','),
        })
        message.success('感谢您的评价')
        break
    }
    actionOpen.value = false
    await load()
  } catch (e) {
    // 并发流转导致状态已变更（40001）：关闭弹窗并刷新到最新状态，避免用户在过期页面上重复操作
    actionOpen.value = false
    await load()
  } finally {
    acting.value = false
  }
}

async function onClassify() {
  classifying.value = true
  try {
    await ticketApi.classify(ticketId.value)
    message.success('AI 分类已更新')
    await load()
  } finally {
    classifying.value = false
  }
}

// ---------- 附件 ----------
async function onUpload(file: File) {
  // 与后端 multipart 限制保持一致，前端先拦截，避免大文件上传完才报错
  if (file.size > 10 * 1024 * 1024) {
    message.error('附件大小不能超过 10MB')
    return false
  }
  uploading.value = true
  try {
    await ticketApi.uploadAttachment(ticketId.value, file)
    message.success('附件上传成功')
    await load()
  } finally {
    uploading.value = false
  }
  // 返回 false 阻止组件内置上传行为，由业务层自行调用接口
  return false
}

async function downloadAttachment(a: any) {
  const blob: any = await ticketApi.downloadAttachment(a.id)
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = a.fileName || `attachment-${a.id}`
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  URL.revokeObjectURL(url)
}

// ---------- 评论 ----------
async function submitComment() {
  const content = commentText.value.trim()
  if (!content) {
    message.warning('请输入回复内容')
    return
  }
  commentSubmitting.value = true
  try {
    await ticketApi.addComment(ticketId.value, { content, internal: commentInternal.value })
    message.success(commentInternal.value ? '内部备注已保存' : '回复已发送')
    commentText.value = ''
    commentInternal.value = false
    comments.value = await ticketApi.comments(ticketId.value)
  } finally {
    commentSubmitting.value = false
  }
}

// ---------- AI 面板 ----------
const aiLoading = reactive({ suggestion: false, similar: false, summary: false, draft: false })
const ai = reactive<{
  suggestion: string
  steps: string[]
  sources: any[]
  similar: any[]
  draft: string
  suggestionMock: boolean
  draftMock: boolean
}>({ suggestion: '', steps: [], sources: [], similar: [], draft: '', suggestionMock: false, draftMock: false })

async function loadSuggestion() {
  aiLoading.suggestion = true
  try {
    const res: any = await ticketApi.aiSuggestion(ticketId.value)
    ai.suggestion = res.suggestion || ''
    ai.steps = res.steps || []
    ai.sources = res.sources || []
    ai.suggestionMock = !!res.mock
    if ((res.similar || []).length) {
      ai.similar = res.similar.map((s: any) => ({ ticket_id: s.ticketId, title: s.title }))
    }
    // 兜底：AI 未返回内容时明确告知用户，而不是点了按钮毫无反应
    if (!ai.suggestion && !ai.steps.length) {
      message.info('AI 暂未生成处理建议，请稍后重试或转人工处理')
    }
  } catch {
    // 请求异常已由全局拦截器提示，这里避免未处理的 Promise 异常
  } finally {
    aiLoading.suggestion = false
  }
}

async function loadSimilar() {
  aiLoading.similar = true
  try {
    const res: any = await ticketApi.aiSimilar(ticketId.value)
    ai.similar = res || []
    if (!ai.similar.length) {
      message.info('暂未找到相似的历史已解决工单')
    }
  } catch {
    // 同上
  } finally {
    aiLoading.similar = false
  }
}

async function loadSummary() {
  aiLoading.summary = true
  try {
    const res: any = await ticketApi.aiSummary(ticketId.value)
    if (res?.summary) {
      ticket.value.aiSummary = res.summary
      message.success('摘要已生成并保存')
    } else {
      message.warning('AI 暂未生成摘要，请稍后重试')
    }
  } catch {
    // 同上
  } finally {
    aiLoading.summary = false
  }
}

async function loadDraft() {
  aiLoading.draft = true
  try {
    const res: any = await ticketApi.aiReplyDraft(ticketId.value)
    ai.draft = res.draft || ''
    ai.draftMock = !!res.mock
    if (!ai.draft) {
      message.info('AI 暂未生成回复草稿，请稍后重试或手动回复')
    }
  } catch {
    // 同上
  } finally {
    aiLoading.draft = false
  }
}

function applyDraft() {
  commentText.value = ai.draft
  message.success('已填入回复框，可修改后发送')
  window.scrollTo({ top: document.body.scrollHeight, behavior: 'smooth' })
}

// 处理记录时间线颜色：关键节点高亮
function logColor(op: string) {
  if (op === 'CREATE') return 'blue'
  if (op === 'RESOLVE' || op === 'ACCEPT' || op === 'RATE') return 'green'
  if (op === 'REJECT' || op === 'REOPEN') return 'orange'
  if (op === 'CLOSE' || op === 'CANCEL') return 'gray'
  return 'blue'
}

watch(
  () => route.params.id,
  (val) => {
    if (val) {
      ai.suggestion = ''
      ai.steps = []
      ai.sources = []
      ai.similar = []
      ai.draft = ''
      load()
    }
  }
)

onMounted(() => {
  load()
  loadOptions()
})
</script>

<style scoped>
.attachment-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 0;
  font-size: 13px;
}

.attachment-item a {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.comment-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
  flex-wrap: wrap;
}

.comment-author {
  font-weight: 500;
  font-size: 13px;
}

.comment-time {
  font-size: 12px;
  margin-left: auto;
}

.comment-content {
  padding-left: 34px;
  font-size: 13px;
}

.comment-content.internal {
  background: #fff7e6;
  border-left: 3px solid #fa8c16;
  padding: 8px 12px;
  border-radius: 4px;
  margin-left: 34px;
}

.comment-editor {
  margin-top: 16px;
  padding-top: 16px;
  border-top: 1px dashed #e8e8e8;
}

.comment-editor-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 10px;
  gap: 12px;
  flex-wrap: wrap;
}

.sla-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.sla-countdown {
  margin-top: 12px;
  font-size: 13px;
  color: #1677ff;
  font-weight: 500;
}

.sla-countdown.danger {
  color: #ff4d4f;
}

.sla-rate {
  margin-top: 12px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
}

.ai-block {
  background: #fafafa;
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 10px;
  font-size: 13px;
}

.ai-block-title {
  font-weight: 600;
  margin-bottom: 6px;
  font-size: 12px;
  color: rgba(0, 0, 0, 0.65);
}

.ai-steps {
  margin: 0;
  padding-left: 18px;
}

.ai-source {
  font-size: 12px;
  padding: 4px 0;
  border-bottom: 1px dashed #eee;
}

.ai-source:last-child {
  border-bottom: none;
}

.log-title {
  font-size: 13px;
}

.rel-item {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  padding: 6px 0;
  border-bottom: 1px dashed #f0f0f0;
  font-size: 13px;
}

.rel-item:last-child {
  border-bottom: none;
}
</style>
