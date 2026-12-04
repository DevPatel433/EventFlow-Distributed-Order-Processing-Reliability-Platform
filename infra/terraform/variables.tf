variable "region" {
  type    = string
  default = "eu-west-2"
}

variable "name" {
  type    = string
  default = "eventflow"
}

variable "image" {
  description = "Container image (ECR URI:tag). The deploy workflow updates this afterwards."
  type        = string
}

variable "desired_count" {
  type    = number
  default = 2
}

variable "alarm_email" {
  description = "Email subscribed to the alarm topic (leave empty to skip)."
  type        = string
  default     = ""
}

variable "max_receive_count" {
  description = "Deliveries before a message moves to the DLQ."
  type        = number
  default     = 5
}
