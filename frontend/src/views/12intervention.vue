<template>
  <div class="intervention-page">
    <!-- ===== 页面标题 ===== -->
    <div class="page-header">
      <h2 class="page-title">
        <el-icon><Tools /></el-icon>
        干预方案管理
      </h2>
      <div class="header-actions">
        <el-button type="primary" @click="handleAdd">
          <el-icon><Plus /></el-icon>
          新增方案
        </el-button>
        <ReportButton kind="intervention" :rows="filteredList" :selected="selectedForExport"
          >导出 Excel</ReportButton
        >
        <el-button type="primary" plain @click="refreshData">
          <el-icon><Refresh /></el-icon>
          刷新
        </el-button>
      </div>
    </div>

    <!-- ===== 统计卡片 ===== -->
    <div class="stats-grid">
      <div class="stat-card total">
        <div class="stat-icon">
          <el-icon><Document /></el-icon>
        </div>
        <div class="stat-info">
          <div class="stat-number">{{ stats.total }}</div>
          <div class="stat-label">总方案数</div>
        </div>
      </div>
      <div class="stat-card ongoing">
        <div class="stat-icon">
          <el-icon><Timer /></el-icon>
        </div>
        <div class="stat-info">
          <div class="stat-number">{{ stats.ongoing }}</div>
          <div class="stat-label">执行中</div>
        </div>
      </div>
      <div class="stat-card completed">
        <div class="stat-icon">
          <el-icon><CircleCheck /></el-icon>
        </div>
        <div class="stat-info">
          <div class="stat-number">{{ stats.completed }}</div>
          <div class="stat-label">已完成</div>
        </div>
      </div>
      <div class="stat-card pending">
        <div class="stat-icon">
          <el-icon><Clock /></el-icon>
        </div>
        <div class="stat-info">
          <div class="stat-number">{{ stats.pendingReview }}</div>
          <div class="stat-label">待审核</div>
        </div>
      </div>
      <div class="stat-card pending">
        <div class="stat-icon">
          <el-icon><VideoPause /></el-icon>
        </div>
        <div class="stat-info">
          <div class="stat-number">{{ stats.paused }}</div>
          <div class="stat-label">已暂停</div>
        </div>
      </div>
      <div class="stat-card rating">
        <div class="stat-icon">
          <el-icon><StarFilled /></el-icon>
        </div>
        <div class="stat-info">
          <div class="stat-number">{{ stats.avgRating }}</div>
          <div class="stat-label">平均评分</div>
        </div>
      </div>
    </div>

    <!-- ===== 筛选区域 ===== -->
    <div class="filter-section">
      <div class="filter-header">
        <div class="filter-title">
          <el-icon><Filter /></el-icon>
          <span>筛选条件</span>
        </div>
        <div class="filter-actions">
          <el-button type="primary" plain @click="resetFilter">
            <el-icon><Refresh /></el-icon>
            重置
          </el-button>
        </div>
      </div>
      <div class="filter-body">
        <el-form :model="filterForm" label-width="80px" inline>
          <el-form-item label="方案名称">
            <el-input
              v-model="filterForm.name"
              placeholder="请输入名称"
              clearable
              style="width: 160px"
              prefix-icon="Search"
            />
          </el-form-item>
          <el-form-item label="干预类型">
            <el-select v-model="filterForm.type" placeholder="全部" clearable style="width: 130px">
              <el-option label="全部" value="" />
              <el-option
                v-for="item in typeOptions"
                :key="item.value"
                :label="item.label"
                :value="item.value"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="状态">
            <el-select
              v-model="filterForm.status"
              placeholder="全部"
              clearable
              style="width: 120px"
            >
              <el-option label="全部" value="" />
              <el-option
                v-for="item in statusOptions"
                :key="item.value"
                :label="item.label"
                :value="item.value"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="优先级">
            <el-select
              v-model="filterForm.priority"
              placeholder="全部"
              clearable
              style="width: 120px"
            >
              <el-option label="全部" value="" />
              <el-option
                v-for="item in priorityOptions"
                :key="item.value"
                :label="item.label"
                :value="item.value"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="关联老人">
            <el-input
              v-model="filterForm.elderName"
              placeholder="请输入老人姓名"
              clearable
              style="width: 150px"
              prefix-icon="Search"
            />
          </el-form-item>
        </el-form>
      </div>
    </div>

    <!-- ===== 卡片列表区域 ===== -->
    <div class="card-section">
      <div class="card-header">
        <div class="card-title">
          <el-icon><List /></el-icon>
          <span>方案列表</span>
          <el-tag size="small" type="info">共 {{ total }} 条</el-tag>
        </div>
      </div>

      <!-- 空状态 -->
      <div v-if="filteredList.length === 0" class="empty-state">
        <el-empty description="暂无干预方案" />
      </div>

      <!-- 卡片列表 -->
      <div v-else class="card-list">
        <div
          v-for="item in paginatedList"
          :key="item.code"
          class="intervention-card"
          :class="statusKey(item.status)"
        >
          <!-- 卡片头部 -->
          <div class="card-top">
            <label class="export-check" @click.stop
              ><input type="checkbox" v-model="selectedForExport" :value="item.id" />
              选中导出</label
            >
            <div class="card-left">
              <div class="card-rating">
                <el-rate
                  v-model="item.rating"
                  disabled
                  show-score
                  text-color="#ff9900"
                  score-template="{value}"
                  style="display: inline-flex; align-items: center"
                />
              </div>
              <span class="card-code">{{ item.code }}</span>
              <span class="card-name">{{ item.name }}</span>
              <el-tag :type="getPriorityType(item.priority)" size="small">
                {{ getPriorityText(item.priority) }}
              </el-tag>
            </div>
            <div class="card-right">
              <el-tag :type="getStatusType(item.status)" size="small">
                {{ getStatusText(item.status) }}
              </el-tag>
            </div>
          </div>

          <!-- 卡片中部 -->
          <div class="card-middle">
            <div class="card-row">
              <span class="card-label">干预类型：</span>
              <el-tag :type="getTypeColor(item.type)" size="small">
                {{ getTypeText(item.type) }}
              </el-tag>
              <span class="card-label" style="margin-left: 20px">负责人：</span>
              <span class="card-value">{{ item.leader }}</span>
            </div>
            <div class="card-row">
              <span class="card-label">适用对象：</span>
              <span class="card-value">{{ item.targetGroup }}</span>
              <span class="card-label" style="margin-left: 20px">关联老人：</span>
              <span class="card-value">
                <el-tag
                  v-for="elder in item.associatedElders"
                  :key="elder"
                  size="small"
                  type="info"
                  style="margin-right: 4px"
                >
                  {{ elderNameOf(elder) }}
                </el-tag>
                <span
                  v-if="!item.associatedElders || item.associatedElders.length === 0"
                  style="color: #ccc"
                >
                  暂无
                </span>
              </span>
            </div>
            <div class="card-row">
              <span class="card-label">执行进度：</span>
              <el-progress
                :percentage="item.progress"
                :color="getProgressColor(item.progress)"
                :stroke-width="8"
                style="width: 200px"
              />
              <span class="card-label" style="margin-left: 20px">计划开始：</span>
              <span class="card-value">{{ item.startDate }}</span>
              <span class="card-label" style="margin-left: 12px">预计完成：</span>
              <span class="card-value">{{ item.endDate }}</span>
            </div>
          </div>

          <!-- 卡片底部 -->
          <div class="card-bottom">
            <el-button size="small" type="primary" link @click="handleView(item)">
              <el-icon><View /></el-icon>
              查看详情
            </el-button>
            <el-button size="small" type="info" link @click="handleRecords(item)">
              <el-icon><Document /></el-icon>
              执行记录
            </el-button>
            <PlanActions :status="item.status" :busy="busy" @action="act($event, item)" />
          </div>
        </div>
      </div>

      <!-- 分页 -->
      <div class="pagination-wrapper">
        <el-pagination
          background
          v-model:current-page="currentPage"
          v-model:page-size="pageSize"
          :page-sizes="[5, 10, 15, 20]"
          :total="total"
          layout="total, sizes, prev, pager, next, jumper"
          @size-change="currentPage = 1"
        >
          <template #total="{ total }">
            <span style="font-weight: 500">共 {{ total }} 条</span>
          </template>
          <template #jumper="{ go }">
            <span style="margin-left: 8px; font-size: 14px; color: #666">前往</span>
            <el-input-number
              :min="1"
              :max="Math.ceil(total / pageSize) || 1"
              :model-value="currentPage"
              @update:model-value="
                (val) => {
                  if (val >= 1 && val <= Math.ceil(total / pageSize)) go(val)
                }
              "
              size="small"
              controls-position="right"
              style="width: 60px; margin: 0 4px"
            />
            <span style="font-size: 14px; color: #666">页</span>
          </template>
        </el-pagination>
      </div>
    </div>

    <!-- ===== 查看详情弹框 ===== -->
    <el-dialog
      v-model="detailVisible"
      title="方案详情"
      width="min(780px, 96vw)"
      :close-on-click-modal="false"
    >
      <div v-if="detailData" class="detail-content">
        <!-- 头部 -->
        <div class="detail-header">
          <div class="detail-title">
            <span class="detail-code">{{ detailData.code }}</span>
            <span class="detail-name">{{ detailData.name }}</span>
            <el-tag :type="getPriorityType(detailData.priority)" size="small">
              {{ getPriorityText(detailData.priority) }}
            </el-tag>
            <el-tag :type="getStatusType(detailData.status)" size="small">
              {{ getStatusText(detailData.status) }}
            </el-tag>
          </div>
          <div class="detail-rating">
            <span class="rating-label">方案评分：</span>
            <el-rate
              v-model="detailData.rating"
              disabled
              show-score
              text-color="#ff9900"
              score-template="{value}"
            />
          </div>
        </div>

        <!-- 流程步骤 -->
        <div class="detail-steps">
          <div class="steps-title">流程进度</div>
          <el-steps :active="detailData.stepIndex" finish-status="success" align-center>
            <el-step
              v-for="step in detailData.steps"
              :key="step.key"
              :title="step.title"
              :description="step.time || ''"
              :status="step.status"
            />
          </el-steps>
        </div>

        <el-divider />

        <!-- 基本信息 -->
        <div class="detail-grid">
          <div class="detail-section">
            <div class="section-title">基本信息</div>
            <div class="detail-item">
              <span class="detail-label">干预类型</span>
              <span class="detail-value">{{ getTypeText(detailData.type) }}</span>
            </div>
            <div class="detail-item">
              <span class="detail-label">负责人</span>
              <span class="detail-value">{{ detailData.leader }}</span>
            </div>
            <div class="detail-item">
              <span class="detail-label">适用对象</span>
              <span class="detail-value">{{ detailData.targetGroup }}</span>
            </div>
            <div class="detail-item">
              <span class="detail-label">执行周期</span>
              <span class="detail-value">{{ detailData.totalWeeks }} 周</span>
            </div>
            <div class="detail-item">
              <span class="detail-label">执行频率</span>
              <span class="detail-value">{{ getFreqText(detailData.frequency) }}</span>
            </div>
            <div class="detail-item">
              <span class="detail-label">创建时间</span>
              <span class="detail-value">{{ detailData.createTime }}</span>
            </div>
          </div>

          <div class="detail-section">
            <div class="section-title">执行统计</div>
            <div class="detail-item">
              <span class="detail-label">总执行次数</span>
              <span class="detail-value"
                >{{ detailData.executedCount }}/{{ detailData.totalCount }}</span
              >
            </div>
            <div class="detail-item">
              <span class="detail-label">执行完成率</span>
              <span class="detail-value">{{ detailData.progress }}%</span>
            </div>
            <div class="detail-item">
              <span class="detail-label">平均评分</span>
              <span class="detail-value">{{ detailData.avgExecRating ?? '—' }}</span>
            </div>
            <div class="detail-item">
              <span class="detail-label">异常次数</span>
              <span class="detail-value">{{ detailData.abnormalCount || 0 }} 次</span>
            </div>
            <div class="detail-item">
              <span class="detail-label">计划开始</span>
              <span class="detail-value">{{ detailData.startDate }}</span>
            </div>
            <div class="detail-item">
              <span class="detail-label">预计完成</span>
              <span class="detail-value">{{ detailData.endDate }}</span>
            </div>
          </div>
        </div>

        <el-divider />

        <div v-if="detailData.actualStartTime || detailData.pausedAt" class="detail-item">
          <span v-if="detailData.actualStartTime"
            >实际开始 {{ formatDateTime(detailData.actualStartTime) }}</span
          >
          <span v-if="detailData.pausedAt">暂停于 {{ formatDateTime(detailData.pausedAt) }}</span>
        </div>
        <div v-if="detailData.summary" class="detail-notes">
          <div class="section-title">方案总结</div>
          <p>{{ detailData.summary }}</p>
          <p>
            完成时间 {{ formatDateTime(detailData.completedAt) }} · 操作人 #{{
              detailData.completedBy
            }}
          </p>
        </div>
        <div v-if="detailData.terminationReason" class="detail-notes">
          <div class="section-title">终止原因</div>
          <p>{{ detailData.terminationReason }}</p>
          <p>
            终止时间 {{ formatDateTime(detailData.terminatedAt) }} · 操作人 #{{
              detailData.terminatedBy
            }}
          </p>
        </div>
        <div v-if="detailData.reviews?.length">
          <div class="section-title">审核历史</div>
          <el-table :data="detailData.reviews" size="small">
            <el-table-column label="审核结果" width="90"
              ><template #default="{ row }">{{
                row.status === 'approved' ? '通过' : '驳回'
              }}</template></el-table-column
            >
            <el-table-column label="审核人" width="140"
              ><template #default="{ row }"
                >{{ row.reviewerName }} #{{ row.reviewerId }}</template
              ></el-table-column
            >
            <el-table-column label="审核时间" width="162"
              ><template #default="{ row }">{{
                formatDateTime(row.reviewedAt)
              }}</template></el-table-column
            >
            <el-table-column label="意见" prop="reviewNote" />
          </el-table>
        </div>

        <!-- 关联老人 -->
        <div class="detail-elders">
          <div class="section-title">关联老人</div>
          <div class="elder-tags">
            <el-tag
              v-for="elder in detailData.associatedElders"
              :key="elder"
              size="large"
              type="info"
              style="margin-right: 8px"
            >
              {{ elderNameOf(elder) }}
            </el-tag>
            <span
              v-if="!detailData.associatedElders || detailData.associatedElders.length === 0"
              style="color: #ccc"
            >
              暂无关联老人
            </span>
          </div>
        </div>

        <el-divider />

        <!-- 干预目标 -->
        <div class="detail-goals">
          <div class="section-title">干预目标</div>
          <ul class="goal-list">
            <li v-for="(goal, idx) in detailData.goals" :key="idx">{{ goal }}</li>
          </ul>
        </div>

        <el-divider />

        <!-- 具体措施 -->
        <div class="detail-measures">
          <div class="section-title">具体措施</div>
          <ul class="measure-list">
            <li v-for="(measure, idx) in detailData.measures" :key="idx">{{ measure }}</li>
          </ul>
        </div>

        <el-divider />

        <!-- 注意事项 -->
        <div class="detail-notes">
          <div class="section-title">注意事项</div>
          <div class="notes-content">{{ detailData.notes || '无' }}</div>
        </div>

        <el-divider />

        <!-- 底部操作 -->
        <div class="detail-actions">
          <PlanActions
            :status="detailData.status"
            :busy="busy"
            @action="act($event, detailData, true)"
          />
          <el-button size="small" link type="primary" @click="handleRecords(detailData)"
            >执行记录</el-button
          >
          <ReportButton kind="plan" :rows="[detailData]">导出报告</ReportButton>
          <el-button @click="detailVisible = false">关闭</el-button>
        </div>
      </div>
    </el-dialog>

    <ExecutionRecords ref="records" :elder-name-of="elderNameOf" @saved="reload" />

    <!-- ===== 新增/编辑弹框 ===== -->
    <el-dialog
      v-model="formDialogVisible"
      :title="formTitle"
      width="min(620px, 96vw)"
      :show-close="!busy"
      :close-on-press-escape="!busy"
      :close-on-click-modal="false"
    >
      <el-form
        ref="formRef"
        :model="formData"
        :disabled="busy"
        :rules="formRules"
        label-width="110px"
      >
        <el-form-item label="方案名称" prop="name">
          <el-input v-model="formData.name" placeholder="请输入方案名称" />
        </el-form-item>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="干预类型" prop="type">
              <el-select v-model="formData.type" placeholder="请选择" style="width: 100%">
                <el-option
                  v-for="item in typeOptions"
                  :key="item.value"
                  :label="item.label"
                  :value="item.value"
                />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="优先级" prop="priority">
              <el-select v-model="formData.priority" placeholder="请选择" style="width: 100%">
                <el-option
                  v-for="item in priorityOptions"
                  :key="item.value"
                  :label="item.label"
                  :value="item.value"
                />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="负责人" prop="leader">
              <el-input v-model="formData.leader" placeholder="请输入负责人" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="适用对象" prop="targetGroup">
              <el-input v-model="formData.targetGroup" placeholder="如：高跌倒风险老人" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="计划开始" prop="startDate">
          <el-date-picker
            v-model="formData.startDate"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
          />
        </el-form-item>
        <el-form-item label="计划结束" prop="endDate">
          <el-date-picker
            v-model="formData.endDate"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
          />
        </el-form-item>
        <el-form-item label="执行频率" prop="frequency">
          <el-input
            v-model.trim="formData.frequency"
            maxlength="50"
            placeholder="如每周4次、每日1次、每月2次"
          />
        </el-form-item>
        <el-form-item label="关联老人">
          <el-select
            v-model="formData.associatedElders"
            multiple
            filterable
            placeholder="请选择关联老人"
            style="width: 100%"
          >
            <el-option
              v-for="item in elderOptions"
              :key="item.value"
              :label="item.label + ' #' + item.value"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="干预目标" prop="goals">
          <el-input
            v-model="formData.goalsText"
            type="textarea"
            :rows="2"
            placeholder="每行一个目标，如：&#10;1. 3个月内降低跌倒风险40%&#10;2. 改善步态稳定性"
          />
        </el-form-item>
        <el-form-item label="具体措施" prop="measures">
          <el-input
            v-model="formData.measuresText"
            type="textarea"
            :rows="2"
            placeholder="每行一个措施，如：&#10;1. 每日平衡训练15分钟&#10;2. 每周3次力量训练"
          />
        </el-form-item>
        <el-form-item label="注意事项">
          <el-input
            v-model="formData.notes"
            type="textarea"
            :rows="2"
            placeholder="请输入注意事项"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="busy" @click="formDialogVisible = false">取消</el-button>
        <el-button :disabled="busy" @click="savePlan(false)">{{
          isEdit ? '保存修改' : '保存草稿'
        }}</el-button>
        <el-button type="primary" :loading="busy" @click="savePlan(true)">
          {{ isEdit ? '保存并提交审核' : '创建并提交审核' }}
        </el-button>
      </template>
    </el-dialog>

    <!-- ===== 审核弹框 ===== -->
    <el-dialog
      v-model="reviewDialogVisible"
      title="审核方案"
      width="min(480px, 96vw)"
      :show-close="!busy"
      :close-on-press-escape="!busy"
      :close-on-click-modal="false"
    >
      <div v-if="reviewData" class="review-content">
        <div class="review-info">
          <div class="review-row">
            <span class="review-label">方案编号</span>
            <span class="review-value" style="font-family: monospace">{{ reviewData.code }}</span>
          </div>
          <div class="review-row">
            <span class="review-label">方案名称</span>
            <span class="review-value">{{ reviewData.name }}</span>
          </div>
          <div class="review-row">
            <span class="review-label">负责人</span>
            <span class="review-value">{{ reviewData.leader }}</span>
          </div>
        </div>
        <el-divider />
        <el-form label-width="80px" :disabled="busy">
          <el-form-item label="审核意见" :required="reviewForm.status === 'rejected'">
            <el-input
              v-model.trim="reviewForm.reviewNote"
              maxlength="1000"
              type="textarea"
              :rows="3"
              placeholder="请输入审核意见..."
            />
          </el-form-item>
          <el-form-item label="审核结果" required>
            <el-radio-group v-model="reviewForm.status">
              <el-radio value="approved">通过</el-radio>
              <el-radio value="rejected">驳回</el-radio>
            </el-radio-group>
          </el-form-item>
        </el-form>
      </div>
      <template #footer>
        <el-button :disabled="busy" @click="reviewDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="busy" @click="submitReview">确认审核</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="finishVisible"
      :title="finishMode === 'complete' ? '完成方案' : '终止方案'"
      width="min(520px, 96vw)"
      :close-on-click-modal="false"
      :show-close="!busy"
      :close-on-press-escape="!busy"
    >
      <el-form label-width="100px" :disabled="busy">
        <el-form-item :label="finishMode === 'complete' ? '方案总结' : '终止原因'" required>
          <el-input
            v-model.trim="finishText"
            type="textarea"
            :rows="4"
            maxlength="1000"
            :placeholder="finishMode === 'complete' ? '请输入方案总结' : '请输入终止原因'"
          />
        </el-form-item>
        <el-form-item v-if="finishMode === 'complete'" label="总体评分" required>
          <el-rate v-model="finishRating" show-score />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="busy" @click="finishVisible = false">取消</el-button>
        <el-button
          :type="finishMode === 'complete' ? 'primary' : 'danger'"
          :loading="busy"
          @click="finishPlan"
        >
          {{ finishMode === 'complete' ? '确认完成' : '确认终止' }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted, watch, nextTick } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance } from 'element-plus'
import {
  Tools,
  Plus,
  Refresh,
  Filter,
  Search,
  Document,
  Timer,
  CircleCheck,
  Clock,
  StarFilled,
  List,
  View,
  VideoPause,
} from '@element-plus/icons-vue'
import ReportButton from '@/components/ReportButton.vue'
import PlanActions from '@/components/intervention/PlanActions.vue'
import ExecutionRecords from '@/components/intervention/ExecutionRecords.vue'
import { mapIntervention, useInterventionData } from '@/composables/useInterventionData'
import {
  createIntervention,
  getInterventionById,
  updateIntervention,
  deleteIntervention,
  reviewIntervention,
  transitionIntervention,
  terminateIntervention,
  completeIntervention,
  type ReviewDTO,
} from '@/api/intervention'
import { statusText } from '@/utils/statusText'
import { formatDateTime } from '@/utils/serializedFields'

const selectedForExport = ref<(number | string)[]>([])
const records = ref<InstanceType<typeof ExecutionRecords>>()
const busy = ref(false)
const {
  stats,
  elderOptions,
  filterForm,
  currentPage,
  pageSize,
  filteredList,
  total,
  paginatedList,
  loadElderOptions,
  elderNameOf,
  loadData,
} = useInterventionData()

// 列表数据、统计、筛选和分页由 useInterventionData 管理。

// 干预类型：库里存的是英文常量（大写 + 下划线），label 走中文。
// 新增类型时这里和 seed_data.sql 要同步，否则筛选下拉点不到。
const typeOptions = [
  { label: '跌倒预防', value: 'FALL_PREVENTION' },
  { label: '认知训练', value: 'COGNITIVE_TRAINING' },
  { label: '慢性病管理', value: 'CHRONIC_DISEASE' },
]

// 状态：以 InterventionStatusEnum 的 code 为准（小写），后端业务写入的也是小写
const statusOptions = [
  { label: '草稿', value: 'draft' },
  { label: '待审核', value: 'pending' },
  { label: '已通过', value: 'approved' },
  { label: '执行中', value: 'ongoing' },
  { label: '已暂停', value: 'paused' },
  { label: '已完成', value: 'completed' },
  { label: '已终止', value: 'terminated' },
]

const priorityOptions = [
  { label: '紧急', value: 'urgent' },
  { label: '重要', value: 'important' },
  { label: '普通', value: 'normal' },
]

// ===== 详情弹框 =====
const detailVisible = ref(false)
type Plan = ReturnType<typeof mapIntervention>
const detailData = ref<Plan>()
const formDialogVisible = ref(false)
const formTitle = ref('新增方案')
const isEdit = ref(false)
const editId = ref<number>()
const formRef = ref<FormInstance>()
const formData = reactive({
  name: '',
  type: '',
  priority: 'normal',
  leader: '',
  targetGroup: '',
  startDate: '',
  endDate: '',
  frequency: '',
  associatedElders: [] as number[],
  goalsText: '',
  measuresText: '',
  notes: '',
})
const formRules = {
  name: [{ required: true, message: '请输入方案名称', trigger: 'blur' }],
  type: [{ required: true, message: '请选择干预类型', trigger: 'change' }],
  leader: [{ required: true, message: '请输入负责人', trigger: 'blur' }],
  frequency: [{ required: true, message: '请输入执行频率', trigger: 'blur' }],
  startDate: [{ required: true, message: '请选择计划开始时间' }],
  endDate: [{ required: true, message: '请选择计划结束时间' }],
}
const reviewDialogVisible = ref(false)
const reviewData = ref<Plan>()
const reviewForm = reactive<ReviewDTO>({ reviewNote: '', status: 'approved' })
const finishVisible = ref(false)
const finishMode = ref<'complete' | 'terminate'>('complete')
const finishText = ref('')
const finishRating = ref(0)
const finishId = ref(0)

// ===== 工具函数 =====
// 枚举归一化：库里 type 是大写常量、status/priority 以后端枚举 code（小写）为准，
// 但历史数据大小写混杂过一轮，统一在这里收口，避免再出现「选了查不到」。
function norm(v: any): string {
  return String(v ?? '').trim()
}

/** 状态比较：忽略大小写，模板里不要再写 item.status === 'xxx' */
function statusIs(value: any, expected: string): boolean {
  return norm(value).toLowerCase() === expected
}

/** 卡片样式 class 依赖小写状态名（CSS 里是 .ongoing / .completed） */
function statusKey(value: any): string {
  return norm(value).toLowerCase()
}

function getStatusType(status) {
  const map = {
    draft: 'info',
    pending: 'warning',
    approved: 'primary',
    ongoing: 'success',
    paused: 'warning',
    completed: 'success',
    terminated: 'danger',
  }
  return map[statusKey(status)] || 'info'
}

function getStatusText(status) {
  return statusText(status, 'interventionStatus')
}

function getPriorityType(priority) {
  const map = {
    urgent: 'danger',
    important: 'warning',
    normal: 'info',
  }
  return map[statusKey(priority)] || 'info'
}

function getPriorityText(priority) {
  return statusText(priority, 'priority')
}

function getTypeText(type) {
  return statusText(type, 'interventionType')
}

function getTypeColor(type) {
  const map = {
    FALL_PREVENTION: 'primary',
    COGNITIVE_TRAINING: 'success',
    CHRONIC_DISEASE: 'warning',
  }
  return map[norm(type).toUpperCase()] || 'info'
}

function getFreqText(frequency) {
  const label = statusText(frequency, 'interventionFrequency')
  return label === '其他' ? frequency : label
}

function getProgressColor(progress) {
  if (progress >= 80) return '#67c23a'
  if (progress >= 50) return '#e6a23c'
  return '#409eff'
}

function resetFilter() {
  Object.assign(filterForm, { name: '', type: '', priority: '', elderName: '', status: '' })
  currentPage.value = 1
}
async function refreshData() {
  await Promise.all([loadElderOptions(), loadData()])
}
async function reload() {
  selectedForExport.value = []
  await loadData()
  if (detailVisible.value && detailData.value) await handleView(detailData.value)
}
async function handleView(item: Plan) {
  try {
    const base = mapIntervention((await getInterventionById(item.id)).data.data)
    const terminated = base.status === 'terminated'
    const steps = [
      { key: 'draft', title: '草稿', time: base.createTime },
      { key: 'pending', title: '待审核', time: '' },
      {
        key: 'approved',
        title: '已通过',
        time:
          base.reviews?.[0]?.status === 'approved'
            ? formatDateTime(base.reviews[0].reviewedAt)
            : '',
      },
    ]
    if (!terminated || base.actualStartTime)
      steps.push({ key: 'ongoing', title: '执行中', time: formatDateTime(base.actualStartTime) })
    if (base.status === 'paused')
      steps.push({ key: 'paused', title: '已暂停', time: formatDateTime(base.pausedAt) })
    steps.push(
      terminated
        ? { key: 'terminated', title: '已终止', time: formatDateTime(base.terminatedAt) }
        : { key: 'completed', title: '已完成', time: formatDateTime(base.completedAt) },
    )
    const index = steps.findIndex((step) => step.key === base.status)
    detailData.value = {
      ...base,
      stepIndex: index,
      steps: steps.map((step, i) => ({
        ...step,
        status:
          i < index
            ? 'success'
            : i > index
              ? 'wait'
              : terminated
                ? 'error'
                : step.key === 'completed'
                  ? 'success'
                  : 'process',
      })),
    }
    detailVisible.value = true
  } catch {
    /* 由拦截器提示详情加载失败。 */
  }
}
async function handleRecords(item: Plan, add = false) {
  try {
    await records.value?.open(item.id, add)
  } catch {
    /* 由拦截器提示。 */
  }
}
function handleAdd() {
  openForm()
}
function openForm(item?: Plan) {
  isEdit.value = !!item
  editId.value = item?.id
  formTitle.value = item ? '编辑草稿' : '新增方案'
  const now = new Date()
  const day = (n: number) =>
    new Date(Date.UTC(now.getFullYear(), now.getMonth(), now.getDate() + n))
      .toISOString()
      .slice(0, 10)
  Object.assign(formData, {
    name: item?.name ?? '',
    type: item?.type ?? '',
    priority: item?.priority ?? 'normal',
    leader: item?.leader ?? '',
    targetGroup: item?.targetGroup ?? '',
    frequency: item ? item.frequency : '每周3次',
    startDate: item ? item.startDate.replace(' ', 'T') : day(0) + 'T00:00:00',
    endDate: item ? item.endDate.replace(' ', 'T') : day(27) + 'T23:59:59',
    associatedElders:
      item?.associatedElders.map(
        (id: number) => elderOptions.value.find((e) => String(e.value) === String(id))?.value ?? id,
      ) ?? [],
    goalsText: item?.goals.join('\n') ?? '',
    measuresText: item?.measures.join('\n') ?? '',
    notes: item?.notes ?? '',
  })
  formDialogVisible.value = true
  nextTick(() => formRef.value?.clearValidate())
}

async function write(task: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  try {
    await task()
    ElMessage.success('操作成功')
    await reload()
  } catch {
    /* 请求拦截器提示失败。各表单仅在写入成功后关闭。 */
  } finally {
    busy.value = false
  }
}
async function savePlan(submit: boolean) {
  if (!(await formRef.value?.validate().catch(() => false))) return
  const { goalsText, measuresText, ...data } = formData
  if (data.startDate > data.endDate) return ElMessage.warning('请核对计划起止时间')
  if (submit && !data.associatedElders.length) return ElMessage.warning('请先关联老人档案')
  const lines = (v: string) =>
    v
      .split('\n')
      .map((s) => s.trim())
      .filter(Boolean)
  const days =
    (Date.parse(data.endDate.slice(0, 10)) - Date.parse(data.startDate.slice(0, 10))) / 86400000 + 1
  const payload = {
    ...data,
    totalWeeks: Math.ceil(days / 7),
    goals: lines(goalsText),
    measures: lines(measuresText),
  }
  await write(async () => {
    if (isEdit.value && editId.value) {
      await updateIntervention(editId.value, payload)
      if (submit) await transitionIntervention(editId.value, 'submit')
    } else {
      await createIntervention({ ...payload, submitForReview: submit })
      currentPage.value = 1
    }
    formDialogVisible.value = false
  })
}
async function act(action: string, item: Plan, fromDetail = false) {
  if (busy.value) return
  if (fromDetail) detailVisible.value = false
  if (action === 'edit') return openForm(item)
  if (action === 'add') return handleRecords(item, true)
  if (action === 'review') {
    reviewData.value = item
    Object.assign(reviewForm, { status: 'approved', reviewNote: '' })
    reviewDialogVisible.value = true
    return
  }
  if (action === 'complete' || action === 'terminate') {
    finishMode.value = action
    finishId.value = item.id
    finishRating.value = 0
    finishText.value = ''
    finishVisible.value = true
    return
  }
  if (action === 'delete') {
    if (
      !(await ElMessageBox.confirm('确认删除该草稿？审核历史会保留。', '删除草稿', {
        type: 'warning',
      })
        .then(() => true)
        .catch(() => false))
    )
      return
    await write(async () => {
      await deleteIntervention(item.id)
    })
  } else if (
    action === 'submit' ||
    action === 'start' ||
    action === 'pause' ||
    action === 'resume'
  ) {
    await write(async () => {
      await transitionIntervention(item.id, action)
    })
  }
}
function submitReview() {
  if (reviewForm.status === 'rejected' && !reviewForm.reviewNote)
    return ElMessage.warning('请填写驳回原因')
  return write(async () => {
    await reviewIntervention(reviewData.value.id, reviewForm)
    reviewDialogVisible.value = false
  })
}
function finishPlan() {
  const complete = finishMode.value === 'complete'
  if (!finishText.value || (complete && !finishRating.value))
    return ElMessage.warning(complete ? '请填写总结及总体评分' : '请填写终止原因')
  return write(async () => {
    if (complete) await completeIntervention(finishId.value, finishText.value, finishRating.value)
    else await terminateIntervention(finishId.value, finishText.value)
    finishVisible.value = false
  })
}

// ===== 生命周期 =====
onMounted(async () => {
  // 先拿老人列表，列表渲染时才能把 associatedElders 里的 id 换成姓名
  await loadElderOptions()
  await loadData()
})
watch(
  filterForm,
  () => {
    selectedForExport.value = []
  },
  { deep: true },
)
</script>

<style scoped>
.card-bottom,
.detail-actions {
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
}
.detail-notes,
.detail-value,
.card-value {
  overflow-wrap: anywhere;
}
.detail-content .section-title {
  margin-top: 14px;
}
.export-check {
  display: inline-flex;
  align-items: center;
  white-space: nowrap;
  gap: 4px;
  font-size: 13px;
  color: #486480;
  cursor: pointer;
  margin: 4px 10px 6px 0;
}
.intervention-page {
  padding: 20px;
  background-color: #f0f2f5;
  min-height: 100%;
}

/* ===== 页面标题 ===== */
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 20px;
}

.page-title {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 22px;
  font-weight: 700;
  color: #1a1a1a;
  margin: 0;
}

.page-title .el-icon {
  font-size: 26px;
  color: #409eff;
}

.header-actions {
  display: flex;
  gap: 8px;
  align-items: center;
}

/* ===== 统计卡片 ===== */
.stats-grid {
  display: grid;
  grid-template-columns: repeat(6, 1fr);
  gap: 16px;
  margin-bottom: 20px;
}

.stat-card {
  display: flex;
  align-items: center;
  background: #fff;
  border-radius: 12px;
  padding: 20px 24px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.06);
  transition: all 0.3s;
  cursor: pointer;
}

.stat-card:hover {
  transform: translateY(-2px);
  box-shadow: 0 4px 20px rgba(0, 0, 0, 0.1);
}

.stat-icon {
  width: 48px;
  height: 48px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 24px;
  margin-right: 16px;
  flex-shrink: 0;
}

.stat-card.total .stat-icon {
  background: #e6f7ff;
  color: #409eff;
}
.stat-card.ongoing .stat-icon {
  background: #f0f9eb;
  color: #67c23a;
}
.stat-card.completed .stat-icon {
  background: #f0f9eb;
  color: #67c23a;
}
.stat-card.pending .stat-icon {
  background: #fdf6ec;
  color: #e6a23c;
}
.stat-card.rating .stat-icon {
  background: #fdf6ec;
  color: #e6a23c;
}

.stat-info {
  flex: 1;
}

.stat-number {
  font-size: 28px;
  font-weight: 700;
  color: #1a1a1a;
  line-height: 1.2;
}

.stat-label {
  font-size: 14px;
  color: #999;
  margin-top: 2px;
}

/* ===== 筛选区域 ===== */
.filter-section {
  background: #fff;
  border-radius: 12px;
  padding: 16px 20px;
  margin-bottom: 16px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.06);
}

.filter-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding-bottom: 12px;
  border-bottom: 1px solid #f0f0f0;
  margin-bottom: 12px;
}

.filter-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 15px;
  font-weight: 600;
  color: #333;
}

.filter-title .el-icon {
  font-size: 18px;
  color: #409eff;
}

.filter-body :deep(.el-form-item) {
  margin-bottom: 8px;
}

/* ===== 卡片区域 ===== */
.card-section {
  background: #fff;
  border-radius: 12px;
  padding: 16px 20px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.06);
}

.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding-bottom: 12px;
  border-bottom: 1px solid #f0f0f0;
  margin-bottom: 16px;
}

.card-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 15px;
  font-weight: 600;
  color: #333;
}

.card-title .el-icon {
  font-size: 18px;
  color: #409eff;
}

.empty-state {
  padding: 40px 0;
}

/* ===== 干预卡片 ===== */
.card-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.intervention-card {
  background: #f8f9fa;
  border-radius: 10px;
  padding: 14px 18px;
  border-left: 4px solid #999;
  transition: all 0.3s;
}

.intervention-card:hover {
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.08);
  transform: translateX(4px);
}

.intervention-card.draft {
  border-left-color: #909399;
}
.intervention-card.pending {
  border-left-color: #e6a23c;
}
.intervention-card.approved {
  border-left-color: #409eff;
}
.intervention-card.ongoing {
  border-left-color: #67c23a;
}
.intervention-card.completed {
  border-left-color: #67c23a;
}
.intervention-card.terminated {
  border-left-color: #f56c6c;
}

.card-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 8px;
}

.card-left {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.card-rating {
  display: inline-flex;
  align-items: center;
}

.card-code {
  font-size: 13px;
  font-weight: 600;
  color: #409eff;
  font-family: monospace;
}

.card-name {
  font-size: 16px;
  font-weight: 600;
  color: #1a1a1a;
}

.card-right {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.card-week {
  font-size: 13px;
  color: #999;
}

.card-middle {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 4px 0;
}

.card-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.card-label {
  font-size: 13px;
  color: #999;
}

.card-value {
  font-size: 13px;
  color: #333;
}

.card-bottom {
  display: flex;
  gap: 4px;
  flex-wrap: wrap;
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px solid #f0f0f0;
}

.card-bottom .el-button {
  font-size: 12px;
  padding: 4px 8px;
}

.card-bottom .el-button .el-icon {
  font-size: 14px;
  margin-right: 2px;
}

/* ===== 分页 ===== */
.pagination-wrapper {
  display: flex;
  justify-content: flex-end;
  padding-top: 16px;
  border-top: 1px solid #f0f0f0;
  margin-top: 16px;
}

/* ===== 详情弹框 ===== */
.detail-content {
  padding: 4px 0;
}

.detail-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 12px;
}

.detail-title {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.detail-code {
  font-size: 16px;
  font-weight: 700;
  color: #409eff;
  font-family: monospace;
}

.detail-name {
  font-size: 18px;
  font-weight: 600;
  color: #1a1a1a;
}

.detail-rating {
  display: flex;
  align-items: center;
  gap: 4px;
}

.rating-label {
  font-size: 14px;
  color: #666;
}

.detail-steps {
  margin: 8px 0 4px 0;
}

.steps-title {
  font-size: 14px;
  font-weight: 600;
  color: #333;
  margin-bottom: 12px;
}

.detail-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px 24px;
}

.detail-section {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.section-title {
  font-size: 14px;
  font-weight: 600;
  color: #333;
  margin-bottom: 4px;
}

.detail-item {
  display: flex;
  justify-content: space-between;
  padding: 4px 0;
  border-bottom: 1px solid #f5f5f5;
}

.detail-label {
  font-size: 13px;
  color: #999;
}

.detail-value {
  font-size: 13px;
  color: #333;
}

.detail-elders {
  margin-top: 4px;
}

.elder-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.detail-goals,
.detail-measures,
.detail-notes {
  margin-top: 4px;
}

.goal-list,
.measure-list {
  margin: 4px 0 0 20px;
  padding: 0;
  font-size: 14px;
  color: #333;
  line-height: 1.8;
}

.goal-list li,
.measure-list li {
  list-style-type: decimal;
}

.notes-content {
  font-size: 14px;
  color: #666;
  padding: 8px 12px;
  background: #f8f9fa;
  border-radius: 6px;
}

.detail-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 8px;
  padding-top: 12px;
  border-top: 1px solid #f0f0f0;
}

/* ===== 执行记录弹框 ===== */
.records-content {
  padding: 4px 0;
}

.records-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.records-title {
  font-size: 16px;
  font-weight: 600;
  color: #1a1a1a;
}

.records-summary {
  display: flex;
  gap: 20px;
  font-size: 14px;
  color: #666;
}

.remark-text {
  display: block;
  max-width: 100px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: #666;
  font-size: 13px;
}

/* ===== 审核弹框 ===== */
.review-content {
  padding: 4px 0;
}

.review-info {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 4px 16px;
}

.review-row {
  display: flex;
  flex-direction: column;
  padding: 4px 0;
}

.review-label {
  font-size: 12px;
  color: #999;
}

.review-value {
  font-size: 14px;
  color: #333;
}

/* ===== 响应式 ===== */
@media (max-width: 1450px) {
  .stats-grid {
    grid-template-columns: repeat(3, 1fr);
  }
}

@media (max-width: 768px) {
  .page-header {
    flex-direction: column;
    align-items: flex-start;
    gap: 12px;
  }

  .stats-grid {
    grid-template-columns: repeat(2, 1fr);
  }

  .filter-body :deep(.el-form-item) {
    display: block;
    width: 100%;
  }

  .filter-body :deep(.el-select) {
    width: 100% !important;
  }
  .filter-body :deep(.el-input) {
    width: 100% !important;
  }

  .detail-grid {
    grid-template-columns: 1fr;
  }

  .card-top {
    flex-direction: column;
    align-items: flex-start;
  }

  .intervention-page {
    padding: 12px;
  }

  .header-actions {
    flex-wrap: wrap;
  }

  .records-summary {
    flex-wrap: wrap;
    gap: 8px;
  }

  .review-info {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 480px) {
  .stats-grid {
    grid-template-columns: 1fr;
  }

  .page-title {
    font-size: 18px;
  }

  .stat-number {
    font-size: 22px;
  }

  .stat-card {
    padding: 16px;
  }

  .card-left {
    flex-wrap: wrap;
  }
  .card-right {
    flex-wrap: wrap;
  }
  .card-bottom {
    flex-wrap: wrap;
  }
}
</style>
