from PIL import Image
import os

# 图标尺寸配置
icon_sizes = {
    'mipmap-mdpi': 48,
    'mipmap-hdpi': 72,
    'mipmap-xhdpi': 96,
    'mipmap-xxhdpi': 144,
    'mipmap-xxxhdpi': 192,
}

# 源图标路径
source_icon = 'app/src/main/res/icon.png'

# 输出目录
output_base = 'app/src/main/res'

# 打开源图标
img = Image.open(source_icon)

# 为每个分辨率生成图标
for directory, size in icon_sizes.items():
    output_dir = os.path.join(output_base, directory)
    os.makedirs(output_dir, exist_ok=True)
    
    # 调整图标大小
    resized = img.resize((size, size), Image.LANCZOS)
    
    # 保存为 webp 格式
    output_path = os.path.join(output_dir, 'ic_launcher.webp')
    resized.save(output_path, 'WEBP', quality=90)
    print(f'Generated {output_path} ({size}x{size})')
    
    # 同时保存圆形图标（简单复制）
    output_path_round = os.path.join(output_dir, 'ic_launcher_round.webp')
    resized.save(output_path_round, 'WEBP', quality=90)
    print(f'Generated {output_path_round} ({size}x{size})')

print('图标生成完成！')
