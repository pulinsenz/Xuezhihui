<template>
  <div class="kb-detail-page" v-loading="loading">
    <!-- 头部卡片：采用 flex-wrap 与弹性 clamp -->
    <header class="detail-header-card">
      <div class="header-left">
        <el-button :icon="ArrowLeft" circle class="back-btn" aria-label="返回" @click="goBack" />
        <div class="head-info">
          <div class="title-row">
            <div class="head-cover-wrap">
              <img v-if="knowledge?.cover" :src="knowledge.cover" class="head-cover" alt="封面" />
              <div v-else class="head-cover head-cover-letter">{{ knowledge?.name?.charAt(0) }}</div>
            </div>
            <div class="head-text-block">
              <div class="head-title-line">
                <h2>{{ knowledge?.name || "知识库" }}</h2>
                <el-tag v-if="isOwner" size="small" type="success" effect="dark">我的</el-tag>
                <el-tag v-else-if="isMember" size="small" type="primary" effect="dark">协作者</el-tag>
                <el-tag v-if="knowledge?.isPublic === 1" size="small" type="success" effect="plain">公开</el-tag>
                <el-tag v-else size="small" type="info" effect="plain">私有</el-tag>
              </div>

              <div class="meta-row">
                <el-avatar :size="18" class="author-avatar">{{ authorChar }}</el-avatar>
                <span class="author-name">{{ knowledge?.authorName || "未知用户" }}</span>
                <span class="dot-divider">·</span>
                <span class="stat"><el-icon><View /></el-icon>{{ knowledge?.viewCount || 0 }} 浏览</span>
                <span class="stat"><el-icon><Star /></el-icon>{{ knowledge?.favoriteCount || 0 }} 收藏</span>
                <span class="dot-divider">·</span>
                <span class="stat"><el-icon><Document /></el-icon>{{ docs.length }} 篇文档</span>
              </div>
              <p v-if="knowledge?.description" class="head-description">{{ knowledge.description }}</p>
            </div>
          </div>
        </div>
      </div>

      <!-- 操作区：弹性收拢防溢出 -->
      <div class="actions">
        <el-button :icon="Refresh" @click="loadDocs()">刷新</el-button>
        <el-button v-if="knowledge" :icon="Search" @click="showRetrievalTest = true">检索测试</el-button>
        <el-button type="warning" plain :icon="MagicStick" @click="goWiki">AI Wiki</el-button>
        <template v-if="!isOwner && !isMember">
          <el-button
            v-if="!knowledge?.isFavorite"
            type="warning"
            plain
            :icon="Star"
            @click="handleFavorite"
          >收藏</el-button>
          <el-button
            v-else
            type="warning"
            :icon="StarFilled"
            @click="handleUnfavorite"
          >已收藏</el-button>
          <el-button :icon="CopyDocument" @click="handleCopy">克隆副本</el-button>
        </template>
        <template v-if="canManage">
          <el-button
            type="primary"
            class="upload-btn"
            :icon="Upload"
            :loading="uploading"
            @click="uploadRef.click()"
          >上传文档</el-button>
          <input
            ref="uploadRef"
            type="file"
            multiple
            class="hidden-input"
            title="可选择多个文件批量上传"
            @change="handleUpload"
          />
        </template>
        <template v-if="isOwner">
          <el-button :icon="Edit" @click="openEditDialog">编辑资料</el-button>
          <el-button :icon="UserFilled" @click="openMemberDialog">协作成员</el-button>
          <el-button type="danger" plain :icon="Delete" @click="handleDeleteKb">删除知识库</el-button>
        </template>
      </div>
    </header>

    <KnowledgeQuestions v-if="knowledge" :knowledge-id="knowledgeId" :is-owner="isOwner" />
    <el-drawer
      v-if="knowledge"
      v-model="showRetrievalTest"
      title="检索测试"
      size="min(640px, 100vw)"
      :close-on-click-modal="false"
    >
      <KnowledgeRetrievalTest :key="knowledgeId" :knowledge-id="knowledgeId" />
    </el-drawer>

    <!-- 文档表格容器卡片 -->
    <div class="docs-main-card" v-if="!loading">
      <div class="card-header-bar">
        <h3 class="docs-heading">文档列表</h3>
        <span class="docs-sub-count">共 {{ docs.length }} 篇</span>
      </div>

      <template v-if="canManage">
        <div class="docs-toolbar">
          <div class="filters-group">
            <span class="filter-label">向量状态:</span>
            <el-segmented
              v-model="category"
              :options="categoryOptions"
              @change="loadDocs()"
            />
          </div>

          <div class="batch-toolbar">
            <el-button
              size="small"
              type="primary"
              plain
              :disabled="!selectedRows.length"
              :icon="RefreshRight"
              @click="handleBatchVectorize"
            >批量入库</el-button>
            <el-button
              size="small"
              :disabled="!selectedRows.length"
              :icon="RefreshLeft"
              @click="handleBatchRemoveVector"
            >批量移除入库</el-button>
            <el-button
              size="small"
              type="danger"
              plain
              :disabled="!selectedRows.length"
              :icon="Delete"
              @click="handleBatchDelete"
            >批量删除</el-button>
          </div>
        </div>
      </template>

      <el-empty
        v-if="docs.length === 0"
        :description="canManage ? '暂无文档，点击右上角上传第一篇文档' : '该知识库暂无文档'"
      />

      <div v-else class="table-wrapper">
        <el-table
          :data="docs"
            row-key="id"
          stripe
          class="doc-table"
          @selection-change="handleSelectionChange"
        >
          <el-table-column v-if="canManage" type="selection" width="48" />
          <el-table-column label="文档名称" min-width="220">
            <template #default="{ row }">
              <div class="doc-name-cell">
                <div class="file-icon-box">
                  <el-icon><Document /></el-icon>
                </div>
                <el-tooltip :content="row.name" placement="top" :show-after="300">
                  <span class="doc-file-name">{{ row.name }}</span>
                </el-tooltip>
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="fileType" label="类型" width="85">
            <template #default="{ row }">
              <el-tag size="small" effect="plain">{{ row.fileType || '未知' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="大小" width="100">
            <template #default="{ row }">{{ formatSize(row.fileSize) }}</template>
          </el-table-column>
          <el-table-column label="切片与入库" min-width="160">
            <template #default="{ row }">
              <VectorTaskProgress
                v-if="row.vectorProgress && (isTaskActive(row.vectorProgress) || row.vectorStatus !== 'FAILED')"
                :task="row.vectorProgress"
              />
              <el-tooltip
                v-else-if="row.vectorStatus === 'FAILED'"
                :content="row.errorMsg || '向量化失败'"
                placement="top"
              >
                <el-tag type="danger" size="small">失败</el-tag>
              </el-tooltip>
              <el-tag
                v-else-if="row.vectorStatus === 'SUCCESS'"
                type="success"
                size="small"
              >已入库</el-tag>
              <el-tooltip
                v-else-if="row.vectorStatus === 'SKIPPED'"
                :content="row.errorMsg || '重复文件'"
                placement="top"
              >
                <el-tag type="info" size="small">重复未入库</el-tag>
              </el-tooltip>
              <el-tag
                v-else-if="row.vectorStatus === 'REMOVED'"
                type="warning"
                size="small"
              >未入库</el-tag>
              <el-tag v-else type="warning" size="small">待处理</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="createTime" label="上传时间" width="160">
            <template #default="{ row }">{{
              row.createTime?.replace('T', ' ').slice(0, 16)
            }}</template>
          </el-table-column>
          <el-table-column label="操作" :width="canManage ? 300 : 140">
            <template #default="{ row }">
              <div class="row-btn-group">
                <el-button size="small" plain @click="handleViewChunks(row)">切片</el-button>
                <el-button size="small" @click="handleDownloadDoc(row)">下载</el-button>
                <template v-if="canManage">
                  <el-button
                    v-if="row.vectorStatus === 'SUCCESS'"
                    size="small"
                    type="warning"
                    plain
                    @click="handleRemoveVector(row)"
                  >移出</el-button>
                  <el-button
                    v-else-if="!isTaskActive(row.vectorProgress) && ['SKIPPED', 'FAILED', 'PENDING', 'REMOVED'].includes(row.vectorStatus)"
                    size="small"
                    type="primary"
                    :loading="busyIds.includes(row.id)"
                    @click="handleReVectorize(row)"
                  >{{ row.vectorStatus === 'SKIPPED' ? '强制入库' : '入库' }}</el-button>
                  <el-button
                    size="small"
                    type="danger"
                    link
                    @click="handlePurgeDoc(row)"
                  >删除</el-button>
                </template>
              </div>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <!-- 编辑知识库弹窗（仅作者） -->
    <el-dialog v-model="editDialogVisible" :close-on-click-modal="false" title="编辑知识库" width="min(460px, calc(100vw - 32px))">
      <el-form :model="editForm" label-position="top">
        <el-form-item label="知识库名称" required>
          <el-input v-model="editForm.name" maxlength="128" />
        </el-form-item>
        <el-form-item label="封面图片">
          <el-upload :show-file-list="false" :http-request="handleCoverUpload" accept="image/*">
            <img v-if="editForm.cover" :src="editForm.cover" class="cover-preview" alt="封面预览" />
            <div v-else class="cover-placeholder"><el-icon><Plus /></el-icon>上传封面</div>
          </el-upload>
        </el-form-item>
        <el-form-item label="知识库简介">
          <el-input v-model="editForm.description" type="textarea" :rows="3" placeholder="可选" maxlength="512" />
        </el-form-item>
        <el-form-item label="公开权限">
          <div class="perm-block">
            <el-radio-group v-model="editForm.isPublic">
              <el-radio :value="0">私有</el-radio>
              <el-radio :value="1">公开</el-radio>
            </el-radio-group>
            <p class="perm-tip">公开后所有人可在公开知识库中检索与浏览</p>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="editing" @click="handleEdit">保存修改</el-button>
      </template>
    </el-dialog>

    <!-- 协作者管理弹窗（仅作者） -->
    <el-dialog v-model="memberDialogVisible" title="协作者团队管理" width="min(540px, calc(100vw - 32px))">
      <div class="invite-row">
        <el-input v-model="inviteAccount" aria-label="被邀请人账号" placeholder="输入被邀请人的账号..." @keyup.enter="handleInvite" />
        <el-button type="primary" :loading="inviting" @click="handleInvite">发送邀请</el-button>
      </div>
      <el-table :data="members" v-loading="membersLoading" size="small">
        <el-table-column label="用户" min-width="140">
          <template #default="{ row }">
            <div class="member-cell">
              <el-avatar :size="22" class="author-avatar">{{ (row.userName || row.userAccount || '?').charAt(0) }}</el-avatar>
              <span class="member-name">{{ row.userName || row.userAccount }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="userAccount" label="账号" min-width="120" />
        <el-table-column label="加入时间" width="160">
          <template #default="{ row }">{{ row.createTime?.replace('T', ' ').slice(0, 19) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="70">
          <template #default="{ row }">
            <el-button size="small" type="danger" link @click="handleRemoveMember(row)">移除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>

    <!-- 向量详情弹窗：展示文档切片 -->
    <el-dialog
      v-model="chunkDialogVisible"
      :title="'向量切片详情 - ' + chunkDocName"
      width="min(740px, calc(100vw - 32px))"
      top="6vh"
    >
      <div v-loading="chunkLoading">
        <el-empty v-if="!chunkLoading && chunks.length === 0" description="该文档暂无切片数据" />
        <div v-else class="chunk-list">
          <div v-for="(chunk, idx) in chunks" :key="idx" class="chunk-item">
            <div class="chunk-head">
              <span class="chunk-badge">切片 #{{ idx + 1 }}</span>
            </div>
            <pre class="chunk-text">{{ chunk }}</pre>
          </div>
        </div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup>
import KnowledgeQuestions from '../components/KnowledgeQuestions.vue'
import KnowledgeRetrievalTest from '../components/KnowledgeRetrievalTest.vue'
import VectorTaskProgress from '../components/VectorTaskProgress.vue'
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  ArrowLeft,
  CopyDocument,
  Delete,
  Document,
  Edit,
  MagicStick,
  Plus,
  Refresh,
  RefreshLeft,
  RefreshRight,
  Search,
  Star,
  StarFilled,
  Upload,
  UserFilled,
  View,
} from '@element-plus/icons-vue'
import {
  addMember,
  batchRemoveVector,
  batchVectorizeDoc,
  copyKnowledge,
  deleteKnowledge,
  downloadDocFile,
  favoriteKnowledge,
  getDocChunks,
  getKnowledge,
  listDocs,
  listMembers,
  purgeDoc,
  reVectorizeDoc,
  removeDocVector,
  removeMember,
  unfavoriteKnowledge,
  updateKnowledge,
  uploadCover,
  uploadDoc,
} from '../api/knowledge'
import { markKnowledgeChanged } from '../utils/tabRefresh'
import { isTaskActive, useTaskPolling } from '../utils/taskProgress'

const route = useRoute()
const router = useRouter()
const knowledgeId = route.params.id

const knowledge = ref(null)
const showRetrievalTest = ref(false)
const docs = ref([])
const loading = ref(false)
const uploading = ref(false)
const busyIds = ref([])
const selectedRows = ref([])
const category = ref('all')
const categoryOptions = [
  { label: '全部', value: 'all' },
  { label: '已入库', value: 'vectorized' },
  { label: '未入库', value: 'unvectorized' },
]
const uploadRef = ref(null)

const isOwner = computed(() => knowledge.value?.isOwner === true)
const isMember = computed(() => knowledge.value?.isMember === true)
const canManage = computed(() => isOwner.value || isMember.value)
const authorChar = computed(() =>
  (knowledge.value?.authorName || '?').charAt(0).toUpperCase()
)

const editDialogVisible = ref(false)
const editing = ref(false)
const editForm = reactive({ name: '', description: '', cover: '', isPublic: 0 })

const memberDialogVisible = ref(false)
const members = ref([])
const membersLoading = ref(false)
const inviteAccount = ref('')
const inviting = ref(false)

const chunkDialogVisible = ref(false)
const chunkLoading = ref(false)
const chunkDocName = ref('')
const chunks = ref([])

let docsRequest = 0
let disposed = false
let inactive = false
const loadDocs = async (quiet = false) => {
  if (disposed) return
  const request = ++docsRequest
  if (!quiet) loading.value = true
  try {
    const result = await listDocs(knowledgeId, 0, category.value, { includeProgress: true, silent: quiet })
    if (disposed || request !== docsRequest) return
    const currentTasks = new Set(result.filter((doc) => isTaskActive(doc.vectorProgress)).map((doc) => doc.vectorProgress.taskId))
    if (quiet && docs.value.some((doc) => isTaskActive(doc.vectorProgress) && !currentTasks.has(doc.vectorProgress.taskId))) {
      markKnowledgeChanged('docs')
    }
    if (!quiet) {
      docs.value = result
    } else {
      const previous = new Map(docs.value.map((doc) => [doc.id, doc]))
      const updated = result.map((doc) => {
        const existing = previous.get(doc.id)
        if (!existing) return doc
        if (JSON.stringify(existing) !== JSON.stringify(doc)) Object.assign(existing, doc, { vectorProgress: doc.vectorProgress })
        return existing
      })
      if (updated.length !== docs.value.length || updated.some((doc, i) => doc !== docs.value[i])) {
        docs.value = updated
      }
    }
  } catch {
    // 轮询失败时保留上次读到的进度，下轮继续查询。
  } finally {
    if (request === docsRequest && !disposed) loading.value = false
  }
}

useTaskPolling(() => docs.value.some((doc) => isTaskActive(doc.vectorProgress)), () => loadDocs(true))

const loadKnowledge = async () => {
  knowledge.value = await getKnowledge(knowledgeId)
}

const handleFavorite = async () => {
  await favoriteKnowledge(knowledgeId)
  ElMessage.success('已收藏，可在「知识库」列表中查看')
  await loadKnowledge()
}

const handleUnfavorite = async () => {
  await unfavoriteKnowledge(knowledgeId)
  ElMessage.success('已取消收藏')
  await loadKnowledge()
}

const handleCopy = async () => {
  try {
    const newId = await copyKnowledge(knowledgeId)
    ElMessage.success('复制成功，你已成为副本作者，可自由编辑')
    router.push('/knowledge/' + newId)
  } catch (e) {
    // 错误已由拦截器提示
  }
}

const openEditDialog = () => {
  editForm.name = knowledge.value?.name || ''
  editForm.description = knowledge.value?.description || ''
  editForm.cover = knowledge.value?.cover || ''
  editForm.isPublic = knowledge.value?.isPublic === 1 ? 1 : 0
  editDialogVisible.value = true
}

const handleCoverUpload = async (options) => {
  const url = await uploadCover(options.file)
  editForm.cover = url
  ElMessage.success('封面上传成功')
}

const handleEdit = async () => {
  if (!editForm.name.trim()) {
    ElMessage.warning('请输入知识库名称')
    return
  }
  editing.value = true
  try {
    await updateKnowledge({
      id: knowledgeId,
      name: editForm.name.trim(),
      description: editForm.description.trim() || undefined,
      cover: editForm.cover || undefined,
      isPublic: editForm.isPublic,
    })
    ElMessage.success('保存成功')
    editDialogVisible.value = false
    await loadKnowledge()
  } finally {
    editing.value = false
  }
}

const handleDeleteKb = async () => {
  await ElMessageBox.confirm(
    '确定删除知识库「' + (knowledge.value?.name || '') + '」吗？其下文档会一并删除。',
    '删除确认',
    { type: 'warning' }
  )
  await deleteKnowledge(knowledgeId)
  ElMessage.success('删除成功')
  router.push('/knowledge')
}

const openMemberDialog = async () => {
  memberDialogVisible.value = true
  inviteAccount.value = ''
  await loadMembers()
}

const loadMembers = async () => {
  membersLoading.value = true
  try {
    members.value = await listMembers(knowledgeId)
  } finally {
    membersLoading.value = false
  }
}

const handleInvite = async () => {
  const account = inviteAccount.value.trim()
  if (!account) {
    ElMessage.warning('请输入被邀请人的账号')
    return
  }
  inviting.value = true
  try {
    await addMember(knowledgeId, { userAccount: account })
    ElMessage.success('消息已发送，等待对方接受')
    inviteAccount.value = ''
    await loadMembers()
  } finally {
    inviting.value = false
  }
}

const handleRemoveMember = async (row) => {
  await ElMessageBox.confirm(
    '确定移除协作者「' + (row.userName || row.userAccount) + '」吗？移除后其将不能管理该知识库。',
    '移除协作者',
    { type: 'warning' }
  )
  await removeMember(knowledgeId, row.userId)
  ElMessage.success('已移除')
  await loadMembers()
}

const handleUpload = async (e) => {
  const files = [...(e.target.files || [])]
  e.target.value = ''
  if (!files.length) return
  uploading.value = true
  let ok = 0
  let duplicate = 0
  let failed = 0
  try {
    for (const file of files) {
      try {
        const taskId = await uploadDoc(knowledgeId, file)
        if (taskId) {
          ok++
        } else {
          duplicate++
        }
      } catch (err) {
        // 单文件错误已由拦截器提示，继续传下一个
        failed++
      }
    }
    if (ok || duplicate) {
      if (ok && category.value === 'vectorized') category.value = 'all'
      await loadDocs()
    }
    if (files.length > 1) {
      const parts = [`共 ${files.length} 个文件`]
      if (ok) parts.push(`${ok} 个已提交向量化`)
      if (duplicate) parts.push(`${duplicate} 个内容重复未入库`)
      if (failed) parts.push(`${failed} 个失败`)
      if (ok) {
        ElMessage.success(parts.join('，'))
      } else if (failed) {
        ElMessage.error(parts.join('，'))
      } else {
        ElMessage.warning(parts.join('，'))
      }
    } else if (duplicate) {
      ElMessage.warning('该文件与已有文档内容相同，默认未入库；可点击「强制入库」')
    } else if (ok) {
      ElMessage.success('上传成功，正在向量化...')
    }
  } finally {
    uploading.value = false
  }
}

const handleReVectorize = async (row) => {
  busyIds.value = [...busyIds.value, row.id]
  try {
    await reVectorizeDoc(knowledgeId, row.id)
    ElMessage.success('已提交，正在向量化...')
    await loadDocs(true)
  } catch (err) {
    // 错误已由拦截器提示
  } finally {
    busyIds.value = busyIds.value.filter((id) => id !== row.id)
  }
}

const handleRemoveVector = async (row) => {
  await ElMessageBox.confirm(
    '确定将文档「' + row.name + '」移出入库吗？将删除其向量，文档记录保留，之后可重新入库。',
    '移除入库',
    { type: 'warning' }
  )
  await removeDocVector(knowledgeId, row.id)
  ElMessage.success('已移出入库')
  loadDocs()
}

const handleSelectionChange = (rows) => {
  selectedRows.value = rows
}

const handlePurgeDoc = async (row) => {
  await ElMessageBox.confirm(
    '确定删除文档「' + row.name + '」吗？将把它从知识库移除，不再显示，且无法恢复。',
    '删除确认',
    { type: 'error' }
  )
  await purgeDoc(knowledgeId, row.id)
  ElMessage.success('已删除')
  loadDocs()
}

const handleBatchRemoveVector = async () => {
  const ids = selectedRows.value.map((r) => r.id)
  if (!ids.length) return
  await ElMessageBox.confirm(
    '确定将选中的 ' + ids.length + ' 个文档移出入库吗？将删除其向量，文档记录保留。',
    '批量移除入库',
    { type: 'warning' }
  )
  const count = await batchRemoveVector(knowledgeId, ids)
  ElMessage.success('已移除 ' + count + ' 个文档的入库')
  loadDocs()
}

const handleBatchDelete = async () => {
  const ids = selectedRows.value.map((r) => r.id)
  if (!ids.length) return
  await ElMessageBox.confirm(
    '确定删除选中的 ' + ids.length + ' 个文档吗？将同时删除其向量，且无法恢复。',
    '批量删除',
    { type: 'error' }
  )
  await Promise.all(ids.map((docId) => purgeDoc(knowledgeId, docId)))
  ElMessage.success('已删除 ' + ids.length + ' 个文档')
  loadDocs()
}

const handleBatchVectorize = async () => {
  const ids = selectedRows.value.filter((row) => !isTaskActive(row.vectorProgress)).map((row) => row.id)
  if (!ids.length) {
    ElMessage.info('所选文档正在处理')
    return
  }
  await ElMessageBox.confirm(
    '确定为选中的 ' + ids.length + ' 个文档提交入库吗？（已入库的会自动跳过）',
    '批量入库',
    { type: 'info' }
  )
  const taskIds = await batchVectorizeDoc(knowledgeId, ids)
  if (!taskIds?.length) {
    ElMessage.info('所选文档均已入库，无需重复入库')
    loadDocs()
    return
  }
  ElMessage.success('已提交 ' + taskIds.length + ' 个文档入库，正在向量化...')
  await loadDocs(true)
}

const blobErrorMessage = async (blob) => {
  if (!(blob instanceof Blob) || !blob.type.includes('application/json')) return null
  try {
    const data = JSON.parse(await blob.text())
    return data && data.code !== 0 ? data.message || '文件操作失败' : null
  } catch {
    return null
  }
}

const handleDownloadDoc = async (row) => {
  try {
    const blob = await downloadDocFile(knowledgeId, row.id)
    const err = await blobErrorMessage(blob)
    if (err) {
      ElMessage.error(err)
      return
    }
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = row.name
    a.click()
    setTimeout(() => URL.revokeObjectURL(url), 60000)
  } catch (e) {
    // 错误已由拦截器提示
  }
}

const handleViewChunks = async (row) => {
  if (isTaskActive(row.vectorProgress)) {
    ElMessage.info('文档正在处理，进度见「切片与入库」')
    return
  }
  if (row.vectorStatus !== 'SUCCESS') {
    ElMessage.info('该文档未入库，暂无切片数据')
    return
  }
  chunkDocName.value = row.name
  chunks.value = []
  chunkDialogVisible.value = true
  chunkLoading.value = true
  try {
    chunks.value = await getDocChunks(knowledgeId, row.id)
  } catch (e) {
    // 保持空态
  } finally {
    chunkLoading.value = false
  }
}

const formatSize = (bytes) => {
  bytes = Number(bytes)
  if (!bytes) return '-'
  if (bytes < 1024) return bytes + ' B'
  if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB'
  return (bytes / 1024 / 1024).toFixed(2) + ' MB'
}

const goBack = () => {
  const { back } = router.options.history.state
  const previous = back ? router.resolve(back) : null
  if (previous && !(previous.name === 'KnowledgeWiki' && previous.params.id === knowledgeId)) {
    router.back()
  } else {
    const fromMine = route.query.from === 'mine' || isOwner.value || isMember.value
    router.push(fromMine ? '/knowledge' : '/public-knowledge')
  }
}

const goWiki = () => {
  router.push({
    name: 'KnowledgeWiki',
    params: { id: knowledgeId },
    state: { wikiDetailBackSteps: 1 },
  })
}

onMounted(() => {
  loadKnowledge()
  loadDocs()
})
onDeactivated(() => { inactive = true })
onActivated(() => {
  if (inactive) loadDocs(true)
  inactive = false
})
onBeforeUnmount(() => { disposed = true })
</script>

<style scoped>
.kb-detail-page {
  display: flex;
  flex-direction: column;
  gap: clamp(12px, 1.5vw, 18px);
  width: 100%;
}

.detail-header-card {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  background: var(--card);
  border: 1px solid var(--line);
  border-radius: var(--r1);
  padding: clamp(14px, 1.8vw, 22px);
  box-shadow: var(--shadow-card);
}

.header-left {
  display: flex;
  align-items: flex-start;
  gap: 14px;
  flex: 1 1 clamp(280px, 35vw, 560px);
  min-width: 0;
}

.back-btn {
  border-color: var(--line);
  color: var(--t3);
  flex-shrink: 0;
  margin-top: 2px;
}

.head-info { min-width: 0; flex: 1; }
.title-row { display: flex; align-items: flex-start; gap: 14px; }
.head-cover-wrap { flex-shrink: 0; }

.head-cover {
  width: 56px;
  height: 56px;
  object-fit: cover;
  border-radius: var(--r3);
}

.head-cover-letter {
  line-height: 56px;
  text-align: center;
  font-size: var(--text-heading);
  font-weight: 700;
  color: var(--card);
  background: var(--brand);
}

.head-text-block { min-width: 0; flex: 1; }
.head-title-line { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.head-title-line h2 {
  margin: 0;
  font-size: var(--text-heading);
  font-weight: 700;
  color: var(--t1);
}

.meta-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 6px;
  font-size: var(--text-muted);
  color: var(--t3);
  flex-wrap: wrap;
}

.author-avatar {
  background: var(--t3);
  color: var(--card);
  font-size: var(--text-muted);
  flex-shrink: 0;
}

.author-name { font-weight: 500; }
.dot-divider { color: var(--t4); }
.stat { display: inline-flex; align-items: center; gap: 4px; }

.head-description {
  margin: 8px 0 0;
  color: var(--t2);
  font-size: var(--text-body);
  line-height: 1.5;
  word-break: break-word;
}

.actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  justify-content: flex-end;
}

.upload-btn {
  background: var(--brand);
  border-color: var(--brand);
  font-weight: 600;
}

.docs-main-card {
  background: var(--card);
  border: 1px solid var(--line);
  border-radius: var(--r1);
  padding: clamp(14px, 1.8vw, 20px);
  box-shadow: var(--shadow-card);
}

.card-header-bar {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin-bottom: 14px;
}

.docs-heading {
  margin: 0;
  font-size: var(--text-heading);
  font-weight: 700;
  color: var(--t1);
}

.docs-sub-count {
  font-size: var(--text-muted);
  color: var(--t4);
}

.docs-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
  flex-wrap: wrap;
}

.filters-group {
  display: flex;
  align-items: center;
  gap: 8px;
}

.filter-label {
  font-size: var(--text-muted);
  font-weight: 600;
  color: var(--t3);
}

.batch-toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.doc-name-cell {
  display: flex;
  align-items: center;
  gap: 8px;
}

.file-icon-box {
  width: 28px;
  height: 28px;
  border-radius: var(--r3);
  background: var(--tint);
  color: var(--brand);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  font-size: var(--text-body);
}

.doc-file-name {
  font-size: var(--text-body);
  font-weight: 600;
  color: var(--t1);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-btn-group {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: nowrap;
}

.hidden-input { display: none; }

.cover-preview {
  width: 100%;
  height: 120px;
  object-fit: cover;
  border-radius: var(--r3);
  display: block;
}

.cover-placeholder {
  width: 100%;
  height: 90px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  border: 1px dashed var(--line);
  border-radius: var(--r3);
  color: var(--t3);
  font-size: var(--text-muted);
  cursor: pointer;
  background: var(--bg);
}

.perm-block {
  width: 100%;
}

.perm-tip {
  margin: 4px 0 0;
  font-size: var(--text-muted);
  color: var(--t3);
}

.invite-row {
  display: flex;
  gap: 10px;
  margin-bottom: 16px;
}

.member-cell {
  display: flex;
  align-items: center;
  gap: 8px;
}

.member-name {
  font-weight: 500;
}

.chunk-list {
  max-height: 60vh;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.chunk-item {
  border: 1px solid var(--line);
  border-radius: var(--r3);
  padding: 12px 16px;
  background: var(--bg);
}

.chunk-head {
  margin-bottom: 8px;
}

.chunk-badge {
  font-size: var(--text-muted);
  font-weight: 700;
  color: var(--brand);
  background: var(--tint-strong);
  padding: 2px 8px;
  border-radius: var(--r3);
}

.chunk-text {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
  font-size: var(--text-body);
  line-height: 1.6;
  color: var(--t2);
}
.actions :deep(.el-button + .el-button),
.batch-toolbar :deep(.el-button + .el-button),
.row-btn-group :deep(.el-button + .el-button) {
  margin-inline-start: 0;
}

.table-wrapper,
.filters-group {
  min-width: 0;
}

.filters-group {
  flex-wrap: wrap;
}

.filters-group :deep(.el-segmented) {
  max-width: 100%;
  overflow-x: auto;
}

.head-title-line,
.author-name {
  overflow-wrap: anywhere;
}

@container (max-width: 540px) {
  .invite-row {
    flex-wrap: wrap;
  }
}
</style>
