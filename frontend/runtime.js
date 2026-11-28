// Classic notice blocks (Tip, Special, Warning, Danger) + official-style switch component
export function createNoticeBlocks () {
  const block = (name, style, scope, icon) => ({
    name,
    render (h) {
      const title = icon ? [h('i', { class: icon }), ' ', this.$slots.title] : [this.$slots.title]
      return h('div', { class: 'text-block ' + style, attrs: { [scope]: '' } }, [
        h('p', { class: 'text-block-title' }, title),
        ' ',
        this.$slots.default
      ])
    }
  })
  return {
    Tip: block('Tip', 'tip', 'data-v-52462c29', 'el-icon-info'),
    Special: block('Special', 'info', 'data-v-c44e4234', null),
    Warning: block('Warning', 'warning', 'data-v-29c86007', 'el-icon-warning'),
    Danger: block('Danger', 'danger', 'data-v-50c79c04', 'el-icon-warning')
  }
}

export function createSbSwitch () {
  return {
    name: 'SbSwitch',
    model: { prop: 'value', event: 'input' },
    props: {
      value: { type: Boolean, default: false },
      disabled: { type: Boolean, default: false },
      label: { type: String, default: '' },
      title: { type: String, default: '' }
    },
    render (h) {
      const input = h('input', {
        class: 'sb-switch',
        attrs: {
          type: 'checkbox',
          role: 'switch',
          disabled: this.disabled,
          'aria-checked': String(this.value),
          'aria-label': this.title || this.label || '启用'
        },
        domProps: { checked: this.value },
        on: {
          change: event => {
            const checked = Boolean(event.target.checked)
            this.$emit('input', checked)
            this.$emit('change', checked)
          }
        }
      })
      const track = h('span', { class: 'sb-switch-track' }, [input, h('span', { class: 'sb-switch-thumb' })])
      const children = [track]
      if (this.label) children.push(h('span', { class: 'sb-switch-text' }, this.label))
      return h('label', {
        class: ['sb-switch-wrap', { 'is-on': this.value, 'is-disabled': this.disabled }],
        attrs: { title: this.title || null },
        on: { click: event => event.stopPropagation() }
      }, children)
    }
  }
}
