<template>
  <div>
    <a-form-item
      v-for="field in schema"
      :key="String(field.key)"
      :label="String(field.label)"
      :required="Boolean(field.required)"
      :name="String(field.key)"
    >
      <!-- 按 form_schema 的字段类型白名单渲染控件，与后端 ServiceCatalogService.FIELD_TYPES 对齐 -->
      <a-input
        v-if="field.type === 'text'"
        :value="modelValue[String(field.key)]"
        :placeholder="placeholderOf(field)"
        allow-clear
        @update:value="(v: string) => setField(String(field.key), v)"
      />
      <a-textarea
        v-else-if="field.type === 'textarea'"
        :value="modelValue[String(field.key)]"
        :rows="3"
        :placeholder="placeholderOf(field)"
        @update:value="(v: string) => setField(String(field.key), v)"
      />
      <a-select
        v-else-if="field.type === 'select'"
        :value="modelValue[String(field.key)]"
        :placeholder="placeholderOf(field)"
        allow-clear
        @update:value="(v: any) => setField(String(field.key), v)"
      >
        <a-select-option v-for="opt in optionsOf(field)" :key="opt" :value="opt">{{ opt }}</a-select-option>
      </a-select>
      <a-radio-group
        v-else-if="field.type === 'radio'"
        :value="modelValue[String(field.key)]"
        @update:value="(v: any) => setField(String(field.key), v)"
      >
        <a-radio v-for="opt in optionsOf(field)" :key="opt" :value="opt">{{ opt }}</a-radio>
      </a-radio-group>
      <a-input-number
        v-else-if="field.type === 'number'"
        :value="modelValue[String(field.key)]"
        :placeholder="placeholderOf(field)"
        style="width: 100%"
        @update:value="(v: any) => setField(String(field.key), v)"
      />
      <a-date-picker
        v-else-if="field.type === 'date'"
        :value="modelValue[String(field.key)]"
        value-format="YYYY-MM-DD"
        style="width: 100%"
        @update:value="(v: any) => setField(String(field.key), v)"
      />
    </a-form-item>
  </div>
</template>

<script setup lang="ts">
/**
 * 服务目录动态表单字段渲染组件。
 * schema 来自目录项 form_schema：{ key, label, type, required, options? }
 */
const props = defineProps<{
  schema: any[]
  modelValue: Record<string, any>
}>()
const emit = defineEmits<{ (e: 'update:modelValue', value: Record<string, any>): void }>()

function setField(key: string, value: any) {
  // 每次生成新对象，保证父组件 v-model 能感知变化
  emit('update:modelValue', { ...props.modelValue, [key]: value })
}

function optionsOf(field: any): string[] {
  return Array.isArray(field?.options) ? field.options.map((o: any) => String(o)) : []
}

function placeholderOf(field: any): string {
  return `请输入${field?.label || ''}`
}
</script>
