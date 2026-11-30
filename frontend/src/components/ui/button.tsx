import type { ComponentProps } from 'react'
import { Slot } from 'radix-ui'
import { Button as BoardButton } from '@/components/boardui/components/base/buttons/button'
import { cn } from '@/lib/utils'

type ButtonVariant = 'default' | 'secondary' | 'outline' | 'ghost'
type ButtonSize = 'default' | 'sm' | 'icon'

type ButtonProps = ComponentProps<'button'> & {
  asChild?: boolean
  variant?: ButtonVariant
  size?: ButtonSize
}

const VARIANT_CLASSES: Record<ButtonVariant, string> = {
  default: 'bg-primary text-primary-foreground hover:bg-primary/90',
  secondary: 'bg-secondary text-secondary-foreground hover:bg-secondary/80',
  outline: 'border border-border bg-background text-foreground hover:bg-muted',
  ghost: 'bg-transparent text-foreground hover:bg-muted',
}

const SIZE_CLASSES: Record<ButtonSize, string> = {
  default: 'min-h-10 px-4 py-2 text-sm',
  sm: 'min-h-8 px-3 py-1.5 text-xs',
  icon: 'h-9 w-9 p-0',
}

export function Button({
  className,
  asChild = false,
  variant = 'default',
  size = 'default',
  ...props
}: ButtonProps) {
  const classes = cn(
    'inline-flex h-auto items-center justify-center gap-2 rounded-md font-medium transition-colors focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:outline-none disabled:cursor-not-allowed disabled:opacity-60',
    VARIANT_CLASSES[variant],
    SIZE_CLASSES[size],
    '**:data-[boardui-label]:gap-2',
    className,
  )

  if (asChild) {
    return (
      <Slot.Root
        data-kubai-trigger=""
        data-slot="button"
        className={classes}
        {...props}
      />
    )
  }

  return (
    <BoardButton
      variant="ghost"
      data-kubai-trigger=""
      data-slot="button"
      className={classes}
      {...props}
    />
  )
}
